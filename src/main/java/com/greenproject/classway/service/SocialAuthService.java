package com.greenproject.classway.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.greenproject.classway.dto.EmailVerifyRequest;
import com.greenproject.classway.dto.LoginResponse;
import com.greenproject.classway.dto.SocialFlowResponse;
import com.greenproject.classway.dto.SocialSignupRequest;
import com.greenproject.classway.entity.AccessTokenBlacklist;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.repository.AccessTokenBlacklistRepository;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.exceptions.UnauthenticatedException;
import com.greenproject.classway.global.UserProvider;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.security.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class SocialAuthService {
    private final JwtTokenProvider tokenProvider;
    private final UserRepository userRepository;
    private final AuthService authService;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenBlacklistRepository accessTokenBlacklistRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient restClient = createRestClient();

    // 실제 값은 .env.local에만 있음, 없으면 빈칸이라 서버는 켜지고 start에서 막힘
    @Value("${KAKAO_CLIENT_ID:}")
    private String kakaoClientId;
    @Value("${KAKAO_CLIENT_SECRET:}")
    private String kakaoClientSecret;
    @Value("${NAVER_CLIENT_ID:}")
    private String naverClientId;
    @Value("${NAVER_CLIENT_SECRET:}")
    private String naverClientSecret;
    @Value("${GOOGLE_CLIENT_ID:}")
    private String googleClientId;
    @Value("${GOOGLE_CLIENT_SECRET:}")
    private String googleClientSecret;
    @Value("${BACKEND_URL:http://localhost:8080}")
    private String backendUrl;

    // 소셜 서버가 응답하지 않을 때 요청이 계속 붙잡혀 있지 않게 (PaymentService와 같은 방식)
    private static RestClient createRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    public UserProvider toProvider(String providerPath) {
        UserProvider provider;
        try {
            provider = UserProvider.valueOf(providerPath.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidStateException("지원하지 않는 소셜 로그인입니다.");
        }
        if (provider == UserProvider.LOCAL) {
            throw new InvalidStateException("지원하지 않는 소셜 로그인입니다.");
        }
        return provider;
    }

    // 시작 단계 흐름 토큰, 콜백에서 state와 nonce를 비교하려고 쿠키에 담아 둠
    public String startToken(String providerPath, String from) {
        UserProvider provider = toProvider(providerPath);
        if (getClientId(provider).isBlank() || getClientSecret(provider).isBlank()) {
            throw new InvalidStateException("소셜 로그인 설정이 없습니다.");
        }

        Map<String, Object> claims = new HashMap<>();
        claims.put("stage", "START");
        claims.put("provider", provider.name());
        claims.put("from", "SIGNUP".equals(from) ? "SIGNUP" : "LOGIN");
        claims.put("state", UUID.randomUUID().toString());
        claims.put("nonce", UUID.randomUUID().toString());
        // PKCE 비밀 값, 규칙상 43~128자라 UUID 두 개를 이어 64자로
        claims.put("codeVerifier", UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""));
        return tokenProvider.generateSocialFlowToken(claims);
    }

    public String authorizeUrl(String startToken) {
        Claims claims = tokenProvider.getSocialFlowClaims(startToken);
        UserProvider provider = UserProvider.valueOf(claims.get("provider", String.class));
        String state = claims.get("state", String.class);

        // 카카오, 네이버는 PKCE(S256)로 승인 코드를 이 시작 요청에 묶음, 구글은 nonce로 확인
        if (provider == UserProvider.KAKAO) {
            return UriComponentsBuilder.fromUriString("https://kauth.kakao.com/oauth/authorize")
                    .queryParam("client_id", kakaoClientId)
                    .queryParam("redirect_uri", callbackUrl(provider))
                    .queryParam("response_type", "code")
                    .queryParam("state", state)
                    .queryParam("code_challenge", codeChallenge(claims.get("codeVerifier", String.class)))
                    .queryParam("code_challenge_method", "S256")
                    .build().encode().toUriString();
        } else if (provider == UserProvider.NAVER) {
            return UriComponentsBuilder.fromUriString("https://nid.naver.com/oauth2/authorize")
                    .queryParam("client_id", naverClientId)
                    .queryParam("redirect_uri", callbackUrl(provider))
                    .queryParam("response_type", "code")
                    .queryParam("scope", "openid")
                    .queryParam("state", state)
                    .queryParam("code_challenge", codeChallenge(claims.get("codeVerifier", String.class)))
                    .queryParam("code_challenge_method", "S256")
                    .build().encode().toUriString();
        } else {
            return UriComponentsBuilder.fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                    .queryParam("client_id", googleClientId)
                    .queryParam("redirect_uri", callbackUrl(provider))
                    .queryParam("response_type", "code")
                    .queryParam("scope", "openid email profile")
                    .queryParam("state", state)
                    .queryParam("nonce", claims.get("nonce", String.class))
                    .build().encode().toUriString();
        }
    }

    // 콜백은 브라우저 화면 이동이라 예외 대신 이동할 프론트 경로를 돌려줌
    public CallbackResult handleCallback(String providerPath, String flowToken, String state, String code, String error) {
        Claims claims = null;
        if (flowToken != null) {
            claims = tokenProvider.getSocialFlowClaims(flowToken);
        }
        if (claims == null
                || !"START".equals(claims.get("stage", String.class))
                || !claims.get("provider", String.class).equalsIgnoreCase(providerPath)
                || state == null
                || !state.equals(claims.get("state", String.class))) {
            return new CallbackResult("/login?social_error=invalid", null);
        }

        String from = claims.get("from", String.class);
        if ("access_denied".equals(error)) {
            String page = "SIGNUP".equals(from) ? "/signup" : "/login";
            return new CallbackResult(page + "?social_error=cancel", null);
        }
        if (error != null || code == null) {
            return new CallbackResult("/login?social_error=fail", null);
        }
        String codeVerifier = claims.get("codeVerifier", String.class);
        // PKCE를 쓰는 카카오, 네이버만 확인, 배포 전에 받은 시작 쿠키에는 이 값이 없어서 제공자에 요청하기 전에 실패 처리
        if (codeVerifier == null && !"GOOGLE".equals(claims.get("provider", String.class))) {
            return new CallbackResult("/login?social_error=fail", null);
        }

        try {
            UserProvider provider = UserProvider.valueOf(claims.get("provider", String.class));
            SocialUser socialUser = fetchSocialUser(provider, code, claims.get("nonce", String.class), codeVerifier);

            Map<String, Object> done = new HashMap<>();
            done.put("stage", "DONE");
            done.put("provider", provider.name());
            done.put("from", from);
            done.put("providerUserId", socialUser.getProviderUserId());
            done.put("email", socialUser.getEmail());
            done.put("emailVerified", socialUser.isEmailVerified());
            done.put("name", socialUser.getName());
            done.put("nickname", socialUser.getNickname());
            done.put("phone", socialUser.getPhone());
            return new CallbackResult("/auth/social/result", tokenProvider.generateSocialFlowToken(done));
        } catch (Exception e) {
            // 소셜 서버 오류, 응답 형식 오류를 모두 같은 실패 화면으로 보냄 (원인은 서버 로그로 확인)
            log.warn("소셜 인증 실패: {}", e.getMessage());
            return new CallbackResult("/login?social_error=fail", null);
        }
    }

    private SocialUser fetchSocialUser(UserProvider provider, String code, String nonce, String codeVerifier) throws JsonProcessingException {
        SocialUser socialUser;
        if (provider == UserProvider.KAKAO) {
            socialUser = fetchKakao(code, codeVerifier);
        } else if (provider == UserProvider.NAVER) {
            socialUser = fetchNaver(code, codeVerifier);
        } else {
            socialUser = fetchGoogle(code, nonce);
        }

        // DB 칸이 100자라 자르지 않고 실패로 처리
        String id = socialUser.getProviderUserId();
        if (id.isBlank() || id.length() > 100) {
            throw new IllegalStateException("소셜 회원 번호가 올바르지 않음");
        }
        return socialUser;
    }

    private SocialUser fetchKakao(String code, String codeVerifier) throws JsonProcessingException {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", kakaoClientId);
        form.add("client_secret", kakaoClientSecret);
        form.add("redirect_uri", callbackUrl(UserProvider.KAKAO));
        form.add("code", code);
        form.add("code_verifier", codeVerifier);
        JsonNode token = postForm("https://kauth.kakao.com/oauth/token", form);

        JsonNode me = getWithBearer("https://kapi.kakao.com/v2/user/me", token.path("access_token").asText(""));
        JsonNode account = me.path("kakao_account");
        boolean emailVerified = account.path("is_email_valid").asBoolean(false)
                && account.path("is_email_verified").asBoolean(false);

        return new SocialUser(
                me.path("id").asText(""),
                textOrNull(account, "email"),
                emailVerified,
                textOrNull(account, "name"),
                textOrNull(account.path("profile"), "nickname"),
                null);
    }

    private SocialUser fetchNaver(String code, String codeVerifier) throws JsonProcessingException {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", naverClientId);
        form.add("client_secret", naverClientSecret);
        form.add("redirect_uri", callbackUrl(UserProvider.NAVER));
        form.add("code", code);
        form.add("code_verifier", codeVerifier);
        JsonNode token = postForm("https://nid.naver.com/oauth2/token", form);

        // 실패해도 200으로 error를 보낼 수 있어서 직접 확인
        String accessToken = token.path("access_token").asText("");
        if (token.hasNonNull("error") || accessToken.isBlank()) {
            throw new IllegalStateException("네이버 토큰 발급 실패: " + token.path("error").asText());
        }

        JsonNode me = getWithBearer("https://openapi.naver.com/v1/nid/me", accessToken);
        if (!"00".equals(me.path("resultcode").asText())) {
            throw new IllegalStateException("네이버 프로필 조회 실패: " + me.path("message").asText());
        }
        JsonNode response = me.path("response");

        // 가입 편의를 위해 인증 여부 값이 없는 네이버 이메일을 그대로 씀, 남의 이메일이 적힌 네이버 계정이면 그 주소를 먼저 차지할 수 있음(감수)
        String email = textOrNull(response, "email");
        // 별명, 휴대전화번호는 폼에 미리 채우기만 함, 형식과 중복은 가입 때 다시 검사
        return new SocialUser(
                response.path("id").asText(""),
                email,
                email != null,
                textOrNull(response, "name"),
                textOrNull(response, "nickname"),
                textOrNull(response, "mobile"));
    }

    private SocialUser fetchGoogle(String code, String nonce) throws JsonProcessingException {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", googleClientId);
        form.add("client_secret", googleClientSecret);
        form.add("redirect_uri", callbackUrl(UserProvider.GOOGLE));
        form.add("code", code);
        JsonNode token = postForm("https://oauth2.googleapis.com/token", form);

        String[] parts = token.path("id_token").asText("").split("\\.");
        if (parts.length != 3) {
            throw new IllegalStateException("구글 id_token 형식 오류");
        }
        // 구글 토큰 주소에서 HTTPS로 직접 받은 토큰이라 서명 검증 대신 값만 확인 (브라우저가 보낸 id_token이면 서명 검증 필요)
        JsonNode payload = objectMapper.readTree(
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));

        String iss = payload.path("iss").asText();
        if (!"https://accounts.google.com".equals(iss) && !"accounts.google.com".equals(iss)) {
            throw new IllegalStateException("구글 iss 불일치");
        }
        if (!googleClientId.equals(payload.path("aud").asText())) {
            throw new IllegalStateException("구글 aud 불일치");
        }
        if (payload.path("exp").asLong(0) * 1000 < System.currentTimeMillis()) {
            throw new IllegalStateException("구글 id_token 만료");
        }
        if (!nonce.equals(payload.path("nonce").asText())) {
            throw new IllegalStateException("구글 nonce 불일치");
        }

        // 구글이 소유를 보장하는 주소(gmail, Workspace의 hd)만 인증된 이메일로 봄
        String email = textOrNull(payload, "email");
        boolean emailVerified = payload.path("email_verified").asBoolean(false)
                && email != null
                && (email.endsWith("@gmail.com") || payload.hasNonNull("hd"));

        return new SocialUser(
                payload.path("sub").asText(""),
                email,
                emailVerified,
                textOrNull(payload, "name"),
                null,
                null);
    }

    private JsonNode postForm(String url, MultiValueMap<String, String> form) throws JsonProcessingException {
        String body = restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);
        return objectMapper.readTree(body);
    }

    private JsonNode getWithBearer(String url, String accessToken) throws JsonProcessingException {
        String body = restClient.get()
                .uri(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(String.class);
        return objectMapper.readTree(body);
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            return null;
        }
        return value.asText();
    }

    // 비밀 값 원문 대신 SHA-256 결과만 보내서, 중간에 봐도 원래 값을 알 수 없게
    static String codeChallenge(String codeVerifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없음", e);
        }
    }

    private String callbackUrl(UserProvider provider) {
        return backendUrl + "/auth/social/" + provider.name().toLowerCase() + "/callback";
    }

    private String getClientId(UserProvider provider) {
        if (provider == UserProvider.KAKAO) {
            return kakaoClientId;
        } else if (provider == UserProvider.NAVER) {
            return naverClientId;
        }
        return googleClientId;
    }

    private String getClientSecret(UserProvider provider) {
        if (provider == UserProvider.KAKAO) {
            return kakaoClientSecret;
        } else if (provider == UserProvider.NAVER) {
            return naverClientSecret;
        }
        return googleClientSecret;
    }

    // 결과 화면이 다음에 보여줄 화면을 고르는 정보
    @Transactional(readOnly = true)
    public SocialFlowResponse getFlow(String flowToken) {
        Claims claims = readDoneClaims(flowToken);
        String from = claims.get("from", String.class);

        User member = findMember(claims);
        if (member != null) {
            checkCanLogin(member);
            return SocialFlowResponse.builder()
                    .status("MEMBER")
                    .from(from)
                    .build();
        }

        String verifiedEmail = signupEmail(claims);
        if (verifiedEmail != null) {
            checkEmailConflict(verifiedEmail);
        }

        // 인증 전이면 소셜 쪽 이메일을 미리 채우기용으로만 보여줌
        String email = verifiedEmail;
        if (email == null) {
            email = claims.get("email", String.class);
        }

        return SocialFlowResponse.builder()
                .status("SIGNUP")
                .from(from)
                .email(email)
                .emailVerified(verifiedEmail != null)
                .name(claims.get("name", String.class))
                .nickname(claims.get("nickname", String.class))
                .phone(claims.get("phone", String.class))
                .build();
    }

    // 인증번호가 맞으면 그 이메일을 흐름 토큰에 기록, 가입할 때 이 주소만 씀
    public String verifyEmail(String flowToken, EmailVerifyRequest request) {
        Claims claims = readDoneClaims(flowToken);
        authService.verifyEmailCode(request);

        Map<String, Object> next = new HashMap<>(claims);
        next.put("verifiedEmail", request.getEmail());
        return tokenProvider.generateSocialFlowToken(next);
    }

    @Transactional
    public LoginResponse login(String flowToken) {
        Claims claims = readDoneClaims(flowToken);
        User member = findMember(claims);
        if (member == null) {
            throw new ResourceNotFoundException("가입된 소셜 계정이 없습니다.");
        }
        checkCanLogin(member);
        consumeSocialFlowToken(claims);
        return authService.issueTokens(member);
    }

    // 회원 저장과 토큰 저장을 한 트랜잭션으로, 토큰 저장이 실패하면 회원도 남지 않음
    @Transactional
    public LoginResponse signup(String flowToken, SocialSignupRequest request) {
        Claims claims = readDoneClaims(flowToken);
        if (findMember(claims) != null) {
            throw new ResourceConflictException("이미 가입된 소셜 계정입니다. 로그인해주세요.");
        }

        String email = signupEmail(claims);
        if (email == null) {
            throw new InvalidStateException("이메일 인증이 필요합니다.");
        }
        // 인증하는 사이에 같은 이메일, 닉네임으로 먼저 가입한 사람이 있을 수 있어서 다시 검사
        checkEmailConflict(email);
        if (userRepository.existsByNickname(request.getNickname())) {
            throw new ResourceConflictException("이미 사용 중인 닉네임입니다.");
        }

        User user = new User();
        user.setEmail(email);
        // 비밀번호 로그인은 쓰지 않지만 명세대로 아무도 모르는 값을 저장
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setProvider(UserProvider.valueOf(claims.get("provider", String.class)));
        user.setProviderUserId(claims.get("providerUserId", String.class));
        user.setName(request.getName());
        user.setNickname(request.getNickname());
        user.setPhone(request.getPhone().replace("-", ""));
        user.setRole(UserRole.STUDENT);
        user.setMarketingAgree(Boolean.TRUE.equals(request.getMarketingAgree()));
        userRepository.save(user);
        consumeSocialFlowToken(claims);

        return authService.issueTokens(user);
    }

    private void consumeSocialFlowToken(Claims claims) {
        String jti = claims.getId();
        if (jti == null || jti.isBlank()) {
            return;
        }
        String key = "SOCIAL_FLOW:" + jti;
        if (accessTokenBlacklistRepository.findByToken(key).isPresent()) {
            throw new UnauthenticatedException("이미 사용된 소셜 인증 정보입니다. 다시 시도해주세요.");
        }
        LocalDateTime expiresAt = claims.getExpiration() != null
                ? claims.getExpiration().toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime()
                : LocalDateTime.now().plusMinutes(10);
        AccessTokenBlacklist entry = new AccessTokenBlacklist();
        entry.setToken(key);
        entry.setExpirationDatetime(expiresAt);
        accessTokenBlacklistRepository.save(entry);
    }

    private Claims readDoneClaims(String flowToken) {
        Claims claims = null;
        if (flowToken != null) {
            claims = tokenProvider.getSocialFlowClaims(flowToken);
        }
        // 콜백을 통과한 토큰만 받음 (시작 단계 토큰으로 가입하는 걸 막음)
        if (claims == null || !"DONE".equals(claims.get("stage", String.class))) {
            throw new UnauthenticatedException("소셜 인증 정보가 없거나 만료되었습니다. 다시 시도해주세요.");
        }
        return claims;
    }

    private User findMember(Claims claims) {
        String providerUserId = claims.get("providerUserId", String.class);
        Optional<User> found = userRepository.findSocialUser(
                UserProvider.valueOf(claims.get("provider", String.class)), providerUserId);

        // DB 비교가 대소문자를 구분하지 않아서 한 번 더 정확히 비교
        if (found.isPresent() && found.get().getProviderUserId().equals(providerUserId)) {
            return found.get();
        }
        return null;
    }

    private void checkCanLogin(User user) {
        if (user.getRole() == UserRole.ADMIN) {
            throw new AuthorizationFailureException("관리자 계정은 소셜 로그인을 사용할 수 없습니다.");
        }
        if (user.getStatus() == UserState.DISABLED) {
            throw new AuthorizationFailureException("이용이 제한된 계정입니다.");
        }
        if (user.getStatus() == UserState.WITHDRAWN) {
            throw new AuthorizationFailureException("탈퇴한 계정입니다.");
        }
    }

    // 소셜이 소유를 보장한 이메일, 아니면 ClassWay에서 인증한 이메일, 둘 다 없으면 null
    private String signupEmail(Claims claims) {
        if (Boolean.TRUE.equals(claims.get("emailVerified", Boolean.class))) {
            return claims.get("email", String.class);
        }
        return claims.get("verifiedEmail", String.class);
    }

    private void checkEmailConflict(String email) {
        Optional<User> owner = userRepository.findByEmail(email);
        if (owner.isEmpty()) {
            return;
        }
        UserProvider provider = owner.get().getProvider();
        if (provider == UserProvider.LOCAL) {
            throw new ResourceConflictException("이메일로 가입된 계정입니다. 이메일로 로그인해주세요.");
        }
        throw new ResourceConflictException(providerName(provider) + "로 가입된 계정입니다. " + providerName(provider) + "로 로그인해주세요.");
    }

    private String providerName(UserProvider provider) {
        if (provider == UserProvider.KAKAO) {
            return "카카오";
        } else if (provider == UserProvider.NAVER) {
            return "네이버";
        }
        return "구글";
    }

    @Getter
    @AllArgsConstructor
    private static class SocialUser {
        private final String providerUserId;
        private final String email;
        private final boolean emailVerified;
        private final String name;
        private final String nickname;
        private final String phone;
    }

    @Getter
    @AllArgsConstructor
    public static class CallbackResult {
        private final String redirectPath;  // 프론트 주소 뒤에 붙일 경로
        private final String flowToken;     // 성공일 때만 있음, null이면 흐름 쿠키를 지움
    }
}
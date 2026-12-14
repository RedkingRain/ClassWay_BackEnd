package com.greenproject.classway.service;

import com.greenproject.classway.entity.AccessTokenBlacklist;
import com.greenproject.classway.repository.AccessTokenBlacklistRepository;
import org.springframework.dao.DataIntegrityViolationException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import com.greenproject.classway.dto.EmailVerifyRequest;
import com.greenproject.classway.dto.PasswordlessResponse;
import com.greenproject.classway.dto.PasswordlessServingResponse;
import com.greenproject.classway.dto.PasswordlessServingResponse.ServingData;
import com.greenproject.classway.entity.EmailVerification;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.exceptions.UnauthenticatedException;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.EmailVerificationRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.security.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordlessService {
    private static final String USER_ID_PREFIX = "classway_";
    private static final String EXPIRED_CODE = "000.1";
    private static final String NOT_REGISTERED = "Passwordless가 등록되지 않은 계정입니다.";
    private static final String SERVER_ERROR = "인증 서버 요청에 실패했습니다. 잠시 후 다시 시도해 주세요.";

    private final UserRepository userRepository;
    private final EmailVerificationRepository emailVerificationRepository;
    private final AccessTokenBlacklistRepository accessTokenBlacklistRepository;
    private final AuthService authService;
    private final JwtTokenProvider tokenProvider;
    private final RestClient restClient = createRestClient();

    @Value("${PASSWORDLESS_URL:}")
    private String passwordlessUrl;

    private static RestClient createRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    // 로그인 시작: 휴대폰 앱으로 승인 요청을 보내고 결과 확인용 토큰 생성
    public PasswordlessResponse.Login startLogin(String email, String ip) {
        User user = userRepository.findByEmail(email).orElse(null);
        // 미가입과 미등록을 같은 문구로 막아 가입 여부가 드러나지 않게
        if (user == null || !isRegistered(user)) {
            throw new ResourceNotFoundException(NOT_REGISTERED);
        }
        if (user.getStatus() != UserState.ACTIVE) {
            throw new UnauthenticatedException("로그인할 수 없는 계정입니다.");
        }

        MultiValueMap<String, String> params = userParams(user.getId());
        params.add("ip", ip);
        ServingData data = requireSuccess(callServingApi(HttpMethod.POST, "/login-trigger", params));

        if (data.getSessionId() == null || data.getSessionId().isBlank() || data.getTerm() <= 0) {
            throw new InvalidStateException(SERVER_ERROR);
        }

        String flowToken = tokenProvider.generatePasswordlessFlowToken(user.getId(), data.getSessionId(), data.getTerm());
        return new PasswordlessResponse.Login(data.getServicePassword(), data.getTerm(), flowToken);
    }

    // 로그인 결과 확인: 앱에서 승인(auth = Y)됐을 때만 토큰 발급
    public PasswordlessResponse.Result checkResult(String flowToken) {
        Claims claims = tokenProvider.getPasswordlessFlowClaims(flowToken);
        if (claims == null) {
            throw new UnauthenticatedException("인증 시간이 지났습니다. 다시 시도해 주세요.");
        }
        Integer userId = claims.get("userId", Integer.class);

        PasswordlessServingResponse response = callServingApi(HttpMethod.GET, "/result", sessionParams(claims));

        // 연결이 잠깐 끊긴 것일 수 있어서 계속 기다림 (토큰이 만료되면 위에서 끝남)
        if (response == null) {
            return new PasswordlessResponse.Result("WAITING", null);
        }
        if (!response.isResult()) {
            if (EXPIRED_CODE.equals(response.getCode())) {
                return new PasswordlessResponse.Result("EXPIRED", null);
            }
            return new PasswordlessResponse.Result("FAILED", null);
        }

        // hash는 대기 중에도 값이 있어서 auth만 봄
        String auth = null;
        if (response.getData() != null) {
            auth = response.getData().getAuth();
        }
        if ("C".equals(auth)) {
            return new PasswordlessResponse.Result("CANCELED", null);
        }
        if (!"Y".equals(auth)) {
            return new PasswordlessResponse.Result("WAITING", null);
        }

        // 기다리는 사이 정지되거나 등록이 해제됐을 수 있어서 다시 확인
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthenticatedException("로그인할 수 없는 계정입니다."));
        if (user.getStatus() != UserState.ACTIVE || !isRegistered(user)) {
            throw new UnauthenticatedException("로그인할 수 없는 계정입니다.");
        }
        useFlowToken(flowToken, claims);
        return new PasswordlessResponse.Result("APPROVED", authService.issueTokens(user));
    }

    private void useFlowToken(String flowToken, Claims claims) {
        AccessTokenBlacklist usedToken = new AccessTokenBlacklist();
        usedToken.setToken(flowToken);
        usedToken.setExpirationDatetime(LocalDateTime.ofInstant(claims.getExpiration().toInstant(), ZoneId.systemDefault()));
        try {
            accessTokenBlacklistRepository.save(usedToken);
        } catch (DataIntegrityViolationException e) {
            throw new UnauthenticatedException("이미 사용한 인증입니다. 다시 시도해 주세요.");
        }
    }

    // 로그인 취소
    public void cancelLogin(String flowToken) {
        Claims claims = tokenProvider.getPasswordlessFlowClaims(flowToken);
        if (claims == null) {
            return;
        }
        PasswordlessServingResponse response = callServingApi(HttpMethod.POST, "/cancel", sessionParams(claims));
        // 이미 만료된 요청은 취소할 것이 없어서 성공으로 봄
        boolean isExpired = response != null && EXPIRED_CODE.equals(response.getCode());
        if (!isSuccess(response) && !isExpired) {
            throw new InvalidStateException(SERVER_ERROR);
        }
    }

    @Transactional(readOnly = true)
    public PasswordlessResponse.Status getStatus() {
        return new PasswordlessResponse.Status(findLoginUser().getPasswordlessEnabled());
    }

    // 등록 QR 발급
    public PasswordlessResponse.Register startRegister() {
        User user = findLoginUser();
        if (isRegistered(user)) {
            throw new ResourceConflictException("이미 Passwordless가 등록되어 있습니다.");
        }
        ServingData data = requireSuccess(callServingApi(HttpMethod.POST, "/register", userParams(user.getId())));
        return new PasswordlessResponse.Register(data.getQr(), data.getServerUrl(), data.getRegisterKey(), data.getTerms());
    }

    // 등록 확인
    public PasswordlessResponse.Status checkRegister() {
        User user = findLoginUser();
        if (isRegistered(user)) {
            return new PasswordlessResponse.Status(true);
        }
        ServingData data = getServingData(callServingApi(HttpMethod.GET, "/status", userParams(user.getId())));
        if (data != null && Boolean.TRUE.equals(data.getExist())) {
            user.setPasswordlessEnabled(true);
            userRepository.save(user);
        }
        return new PasswordlessResponse.Status(user.getPasswordlessEnabled());
    }

    public void release() {
        User user = findLoginUser();
        if (!isRegistered(user)) {
            throw new ResourceConflictException(NOT_REGISTERED);
        }
        withdraw(user);
    }

    // 재설정 인증번호: 가입, 등록 여부가 드러나지 않게 대상이 아니어도 같은 성공 응답
    public void sendResetCode(String email) {
        User user = userRepository.findByEmail(email).orElse(null);
        if (user != null && user.getStatus() == UserState.ACTIVE && isRegistered(user)) {
            authService.sendVerificationEmail(email);
        }
    }

    // 탈퇴는 이미 끝나서 회원 조회부터 어떤 오류든 응답을 실패로 바꾸지 않음, DB는 성공했을 때만 false
    public void cleanUpAfterWithdraw() {
        try {
            User user = userRepository.findByEmail(SecurityContextHolder.getContext().getAuthentication().getName()).orElse(null);
            if (user != null && isRegistered(user)) {
                withdraw(user);
            }
        } catch (RuntimeException e) {
            log.warn("탈퇴 회원 Passwordless 해제 실패", e);
        }
    }

    // 재설정: 휴대폰을 잃어버린 회원이 이메일 인증으로 등록을 해제
    // 해제가 실패하면 번호 삭제까지 되돌리려고 외부 호출이 있어도 트랜잭션으로 묶음
    @Transactional
    public void reset(EmailVerifyRequest request) {
        authService.verifyEmailCode(request);
        EmailVerification verified = emailVerificationRepository.findTopByEmailOrderByIdDesc(request.getEmail()).orElse(null);
        if (verified == null || !verified.getCode().equals(request.getCode())) {
            throw new UnauthenticatedException("인증번호가 만료되었습니다. 재발송하여 인증해주세요.");
        }
        User user = userRepository.findByEmail(request.getEmail()).orElse(null);
        if (user == null || user.getStatus() != UserState.ACTIVE || !isRegistered(user)) {
            throw new InvalidStateException(NOT_REGISTERED);
        }
        // 동시에 온 요청은 앞 요청이 끝날 때까지 기다렸다가 지울 게 없어서 0
        if (emailVerificationRepository.deleteCode(verified.getId()) == 0) {
            throw new UnauthenticatedException("인증번호가 만료되었습니다. 재발송하여 인증해주세요.");
        }
        withdraw(user);
        emailVerificationRepository.deleteOlderCodes(request.getEmail(), verified.getId());
    }

    private void withdraw(User user) {
        PasswordlessServingResponse response = callServingApi(HttpMethod.POST, "/withdrawal", userParams(user.getId()));
        // 인증 서버에서는 지워졌는데 응답만 끊긴 경우도 성공으로 봐야 다시 해제할 수 있음
        if (!isSuccess(response) && !isRemovedOnServer(user)) {
            throw new InvalidStateException(SERVER_ERROR);
        }
        user.setPasswordlessEnabled(false);
        userRepository.save(user);
    }

    private User findLoginUser() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));
    }

    // 등록 여부
    private boolean isRegistered(User user) {
        return Boolean.TRUE.equals(user.getPasswordlessEnabled());
    }

    // 확인을 못 하면(연결 실패, 실패 응답) 지워졌다고 보지 않음
    private boolean isRemovedOnServer(User user) {
        ServingData data = getServingData(callServingApi(HttpMethod.GET, "/status", userParams(user.getId())));
        return data != null && Boolean.FALSE.equals(data.getExist());
    }

    // 서빙 API 응답이 있고 result가 true인지
    private boolean isSuccess(PasswordlessServingResponse response) {
        return response != null && response.isResult();
    }

    // 성공한 응답의 data, 실패나 data가 없으면 null
    private ServingData getServingData(PasswordlessServingResponse response) {
        if (!isSuccess(response)) {
            return null;
        }
        return response.getData();
    }

    private MultiValueMap<String, String> sessionParams(Claims claims) {
        MultiValueMap<String, String> params = userParams(claims.get("userId", Integer.class));
        params.add("sessionId", claims.get("sessionId", String.class));
        return params;
    }

    private MultiValueMap<String, String> userParams(Integer userId) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("userId", USER_ID_PREFIX + userId);
        return params;
    }

    // 연결 실패나 읽을 수 없는 응답이면 null
    private PasswordlessServingResponse callServingApi(HttpMethod method, String path, MultiValueMap<String, String> params) {
        URI uri = UriComponentsBuilder.fromUriString(passwordlessUrl + "/api/passwordless" + path)
                .queryParams(params)
                .encode()
                .build()
                .toUri();
        try {
            return restClient.method(method).uri(uri).retrieve().body(PasswordlessServingResponse.class);
        } catch (RestClientException | IllegalArgumentException e) {
            log.warn("Passwordless 서빙 API 호출 실패: {} {}", path, e.getMessage());
            return null;
        }
    }

    // 꼭 성공해야 하는 요청용 (QR 발급, 로그인 시작), 실패면 바로 400
    private ServingData requireSuccess(PasswordlessServingResponse response) {
        ServingData data = getServingData(response);
        if (data == null) {
            throw new InvalidStateException(SERVER_ERROR);
        }
        return data;
    }
}
package com.greenproject.classway.controller;

import com.greenproject.classway.dto.*;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.service.AuthService;
import com.greenproject.classway.service.SocialAuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.greenproject.classway.service.PasswordlessService;

import java.net.URI;
import java.time.Duration;

@Tag(name="ClassWay 회원 계정 관련 API", description = "회원 계정 관리 API 모듈입니다.")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService authService;
    private final SocialAuthService socialAuthService;
    private final PasswordlessService passwordlessService;
    private static final String REFRESH_COOKIE = "refresh_token";
    private static final String SOCIAL_FLOW_COOKIE = "social_flow";
    private static final String PASSWORDLESS_FLOW_COOKIE = "passwordless_flow";

    // 소셜 인증 뒤 돌아갈 프론트 주소, 요청 값이 아니라 설정 값으로 고정 (다른 사이트로 보내는 공격 방지)
    @Value("${FRONT_URL:http://localhost:5173}")
    private String frontUrl;

    @Value("${app.cookie.secure:false}")
    private boolean cookieSecure;

    @Value("${app.cookie.same-site:Lax}")
    private String cookieSameSite;

    @Operation(summary = "수강생 회원가입 API", description = "수강생의 회원가입 진행(password 기반)")
    @PostMapping("/signup/student")
    public ResponseEntity<ApiResponse<Void>> signupStudent(@Valid @ModelAttribute SignupStudentRequest signupStudentRequest) {
        authService.signupStudent(signupStudentRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "강사 회원가입 API", description = "강사의 회원가입 진행(password 기반)")
    @PostMapping("/signup/tutor")
    public ResponseEntity<ApiResponse<Void>> signupTutor(@Valid @ModelAttribute SignupTutorRequest signupTutorRequest) {
        authService.signupTutor(signupTutorRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "로그인 API", description = "password 기반 로그인")
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(
            @Valid @RequestBody LoginRequest loginRequest
    ) {
        LoginResponse result = authService.login(loginRequest);

        // 리프레시 토큰은 JSON 대신 HttpOnly 쿠키로 보내서 JS(XSS)가 읽지 못하게 함
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(result.getRefreshToken(), Duration.ofDays(7)))
                .body(ApiResponse.ok(result));
    }

    @Operation (summary = "현재 사용자 정보 조회 API", description = "인증된 사용자의 ID, 이메일, 이름, 역할을 반환")
    @GetMapping("/me")
    public ResponseEntity<ApiResponse<MyInfoResponse>> getUserInfo(
            @RequestHeader("Authorization") String authorization
    ) {
        // 인증 필터를 통과한 요청의 헤더에서 "Bearer" 접두사 제거
        String accessToken = authorization.substring(7);

        // 서비스에서 현재 계정 정보를 조회
        MyInfoResponse result = authService.getUserInfo(accessToken);

        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "로그아웃 API", description = "로그아웃하여 사용중인 엑세스 토큰 blacklist 관리 및 리프레시 토큰 삭제")
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @RequestHeader("Authorization") String authorization
    ) {
        String accessToken = authorization.substring(7);
        authService.logout(accessToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO))
                .body(ApiResponse.ok());
    }

    @Operation(summary = "로그인한 회원 비밀번호 변경")
    @PatchMapping("/password/change")
    public ResponseEntity<ApiResponse<Void>> changePassword(
            @Valid @RequestBody PasswordChangeRequest request,
            @RequestHeader("Authorization") String authorization) {
        authService.changePassword(request, authorization.substring(7));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO))
                .body(ApiResponse.ok());
    }

    @Operation(summary = "엑세스 토큰 재발급 API", description = "엑세스 토큰의 짧은 만료 주기로 강제 로그아웃 방지를 위해 리프레시 토큰이 살아 있을 동안 엑세스 토큰 재발급")
    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<RefreshResponse>> refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken
    ) {
        // 리프레시 토큰을 이용해 새로운 엑세스 토큰을 재발급 받는 API
        RefreshResponse response = authService.refresh(refreshToken);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "닉네임 중복 확인 API", description = "닉네임이 이미 존재하는지 확인")
    @PostMapping("/nickname_duplicate_check")
    public ResponseEntity<ApiResponse<DuplicateCheckResponse>> checkNicknameDuplicate(
            @Valid @RequestBody NicknameCheckRequest nicknameCheckRequest
    ) {
        authService.checkNicknameDuplicate(nicknameCheckRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "이메일 중복 확인 및 인증 API", description = "이메일이 존재하는지 확인 후 인증번호 메일 발송")
    @PostMapping("/email_check")
    public ResponseEntity<ApiResponse<Void>> checkEmail(
            @Valid @RequestBody EmailCheckRequest emailCheckRequest
    ) {
        authService.checkEmail(emailCheckRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "이메일 인증코드 전송 API", description = "이메일 인증번호 메일 발송")
    @PostMapping("/email_confirm_code_send")
    public ResponseEntity<ApiResponse<Void>> checkConfirmEmail(
            @Valid @RequestBody EmailCheckRequest emailCheckRequest
    ) {
        authService.sendVerificationEmail(emailCheckRequest.getEmail());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "이메일 인증번호 확인 API", description = "발송된 이메일 인증번호 일치 여부 및 유효시간 검증")
    @PostMapping("/email_code_check")
    public ResponseEntity<ApiResponse<Void>> verifyEmailCode(
            @Valid @RequestBody EmailVerifyRequest emailVerifyRequest
    ) {
        authService.verifyEmailCode(emailVerifyRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "아이디(이메일) 찾기 API", description = "이름과 전화번호로 회원 이메일을 조회하여 마스킹 처리 후 반환")
    @PostMapping("/find_email")
    public ResponseEntity<ApiResponse<FindEmailResponse>> findEmail(
            @Valid @RequestBody FindEmailRequest findEmailRequest
    ) {
        FindEmailResponse result = authService.findEmail(findEmailRequest);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "비밀번호 초기화 API", description = "이메일 인증 후 새로운 비밀번호로 초기화")
    @PatchMapping("/password_reset")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @Valid @RequestBody PasswordResetRequest passwordResetRequest
    ) {
        authService.resetPassword(passwordResetRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "패스워드 초기화 인증번호 발송 API", description = "전달받은 이메일이 소셜 로그인 계정인지 확인 후 아닐 시 인증번호 발송")
    @PostMapping("/password_reset/check_email")
    public ResponseEntity<ApiResponse<Void>> socialCheckEmailSend(
            @Valid @RequestBody EmailCheckRequest emailCheckRequest
    ) {
        authService.socialCheckEmailSend(emailCheckRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "소셜 인증 시작 API", description = "흐름 쿠키를 만들고 카카오, 네이버, 구글 인증 화면으로 이동 (from: LOGIN 또는 SIGNUP)")
    @GetMapping("/social/{provider}/start")
    public ResponseEntity<Void> socialStart(
            @PathVariable String provider,
            @RequestParam(required = false) String from
    ) {
        try {
            String flowToken = socialAuthService.startToken(provider, from);
            return ResponseEntity.status(HttpStatus.FOUND)
                    .header(HttpHeaders.SET_COOKIE, socialFlowCookie(flowToken, Duration.ofMinutes(10)))
                    .location(URI.create(socialAuthService.authorizeUrl(flowToken)))
                    .build();
        } catch (InvalidStateException e) {
            // 화면 이동 요청이라 JSON 오류 대신 로그인 화면으로 보냄
            return redirectToFront("/login?social_error=fail", null);
        }
    }

    @Operation(summary = "소셜 인증 콜백 API", description = "소셜 서비스가 code, state를 붙여 보내는 주소, 확인 후 프론트 결과 화면으로 이동")
    @GetMapping("/social/{provider}/callback")
    public ResponseEntity<Void> socialCallback(
            @PathVariable String provider,
            @CookieValue(name = SOCIAL_FLOW_COOKIE, required = false) String flowToken,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String error
    ) {
        SocialAuthService.CallbackResult result = socialAuthService.handleCallback(provider, flowToken, state, code, error);
        return redirectToFront(result.getRedirectPath(), result.getFlowToken());
    }

    @Operation(summary = "소셜 인증 상태 조회 API", description = "기존 회원이면 MEMBER, 아니면 SIGNUP과 미리 채울 정보")
    @GetMapping("/social/flow")
    public ResponseEntity<ApiResponse<SocialFlowResponse>> socialFlow(
            @CookieValue(name = SOCIAL_FLOW_COOKIE, required = false) String flowToken
    ) {
        return ResponseEntity.ok(ApiResponse.ok(socialAuthService.getFlow(flowToken)));
    }

    @Operation(summary = "소셜 가입 이메일 인증번호 확인 API", description = "인증번호가 맞으면 그 이메일을 흐름 쿠키에 기록 (발송은 /auth/email_check)")
    @PostMapping("/social/email_code_check")
    public ResponseEntity<ApiResponse<Void>> socialEmailCodeCheck(
            @CookieValue(name = SOCIAL_FLOW_COOKIE, required = false) String flowToken,
            @Valid @RequestBody EmailVerifyRequest emailVerifyRequest
    ) {
        String nextToken = socialAuthService.verifyEmail(flowToken, emailVerifyRequest);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, socialFlowCookie(nextToken, Duration.ofMinutes(10)))
                .body(ApiResponse.ok());
    }

    @Operation(summary = "소셜 로그인 API", description = "이미 가입한 소셜 회원 로그인")
    @PostMapping("/social/login")
    public ResponseEntity<ApiResponse<LoginResponse>> socialLogin(
            @CookieValue(name = SOCIAL_FLOW_COOKIE, required = false) String flowToken
    ) {
        return socialLoginResponse(socialAuthService.login(flowToken));
    }

    @Operation(summary = "소셜 회원가입 API", description = "추가 정보와 약관 동의로 수강생 가입 후 바로 로그인")
    @PostMapping("/social/signup")
    public ResponseEntity<ApiResponse<LoginResponse>> socialSignup(
            @CookieValue(name = SOCIAL_FLOW_COOKIE, required = false) String flowToken,
            @Valid @RequestBody SocialSignupRequest socialSignupRequest
    ) {
        return socialLoginResponse(socialAuthService.signup(flowToken, socialSignupRequest));
    }

    @Operation(summary = "Passwordless 로그인 시작 API", description = "앱으로 승인 요청을 보내고 인증 숫자와 남은 시간(초)을 반환, 진행 상태는 쿠키로")
    @PostMapping("/passwordless/login")
    public ResponseEntity<ApiResponse<PasswordlessResponse.Login>> passwordlessLogin(
            @Valid @RequestBody EmailCheckRequest emailCheckRequest,
            HttpServletRequest request
    ) {
        PasswordlessResponse.Login result = passwordlessService.startLogin(emailCheckRequest.getEmail(), clientIp(request));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, passwordlessFlowCookie(result.getFlowToken(), Duration.ofSeconds(result.getTerm())))
                .body(ApiResponse.ok(result));
    }

    @Operation(summary = "Passwordless 로그인 결과 API", description = "WAITING이면 다시 호출, APPROVED면 로그인 응답과 리프레시 쿠키 (CANCELED, EXPIRED, FAILED는 종료)")
    @PostMapping("/passwordless/result")
    public ResponseEntity<ApiResponse<PasswordlessResponse.Result>> passwordlessResult(
            @CookieValue(name = PASSWORDLESS_FLOW_COOKIE, required = false) String flowToken
    ) {
        PasswordlessResponse.Result result = passwordlessService.checkResult(flowToken);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (result.getLogin() != null) {
            response.header(HttpHeaders.SET_COOKIE, refreshCookie(result.getLogin().getRefreshToken(), Duration.ofDays(7)));
        }
        // 대기 중이 아니면 끝난 요청이라 흐름 쿠키를 지움
        if (!"WAITING".equals(result.getStatus())) {
            response.header(HttpHeaders.SET_COOKIE, passwordlessFlowCookie("", Duration.ZERO));
        }
        return response.body(ApiResponse.ok(result));
    }

    @Operation(summary = "Passwordless 로그인 취소 API", description = "휴대폰 앱 승인 요청을 취소하고 흐름 쿠키를 지움")
    @PostMapping("/passwordless/cancel")
    public ResponseEntity<ApiResponse<Void>> passwordlessCancel(
            @CookieValue(name = PASSWORDLESS_FLOW_COOKIE, required = false) String flowToken
    ) {
        passwordlessService.cancelLogin(flowToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, passwordlessFlowCookie("", Duration.ZERO))
                .body(ApiResponse.ok());
    }

    @Operation(summary = "Passwordless 재설정 인증번호 발송 API", description = "등록된 회원에게만 발송, 아니어도 같은 성공 응답")
    @PostMapping("/passwordless/reset/send_code")
    public ResponseEntity<ApiResponse<Void>> passwordlessResetSendCode(
            @Valid @RequestBody EmailCheckRequest emailCheckRequest
    ) {
        passwordlessService.sendResetCode(emailCheckRequest.getEmail());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "Passwordless 재설정 API", description = "이메일 인증번호 확인 후 등록 해제")
    @PostMapping("/passwordless/reset")
    public ResponseEntity<ApiResponse<Void>> passwordlessReset(
            @Valid @RequestBody EmailVerifyRequest emailVerifyRequest
    ) {
        passwordlessService.reset(emailVerifyRequest);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    // 배포는 Cloudflare, ALB를 거쳐 getRemoteAddr()가 ALB 주소라 Cloudflare가 넣은 원래 IP를 먼저 봄
    private String clientIp(HttpServletRequest request) {
        String ip = request.getHeader("CF-Connecting-IP");
        if (ip == null || ip.isBlank()) {
            return request.getRemoteAddr();
        }
        return ip;
    }

    // 리프레시 쿠키는 발급하고, 다 쓴 흐름 쿠키는 지움
    private ResponseEntity<ApiResponse<LoginResponse>> socialLoginResponse(LoginResponse result) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(result.getRefreshToken(), Duration.ofDays(7)))
                .header(HttpHeaders.SET_COOKIE, socialFlowCookie("", Duration.ZERO))
                .body(ApiResponse.ok(result));
    }

    // 성공이면 새 흐름 쿠키, 실패면 흐름 쿠키를 지우고 프론트로 이동
    private ResponseEntity<Void> redirectToFront(String path, String flowToken) {
        String cookie;
        if (flowToken != null) {
            cookie = socialFlowCookie(flowToken, Duration.ofMinutes(10));
        } else {
            cookie = socialFlowCookie("", Duration.ZERO);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.SET_COOKIE, cookie)
                .location(URI.create(frontUrl + path))
                .build();
    }

    private String refreshCookie(String token, Duration maxAge) {
        // 로그인, 재발급, 로그아웃 요청에만 쿠키가 붙도록 경로 제한
        return httpOnlyCookie(REFRESH_COOKIE, token, "/auth", maxAge);
    }

    private String socialFlowCookie(String token, Duration maxAge) {
        // 소셜 인증 API에만 붙도록 경로 제한
        return httpOnlyCookie(SOCIAL_FLOW_COOKIE, token, "/auth/social", maxAge);
    }

    private String passwordlessFlowCookie(String token, Duration maxAge) {
        // 패스워드리스 API에만 붙도록 경로 제한
        return httpOnlyCookie(PASSWORDLESS_FLOW_COOKIE, token, "/auth/passwordless", maxAge);
    }

    private String httpOnlyCookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(cookieSameSite)
                .path(path)
                .maxAge(maxAge)
                .build()
                .toString();
    }
}

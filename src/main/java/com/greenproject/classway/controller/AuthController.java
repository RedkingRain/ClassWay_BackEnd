package com.greenproject.classway.controller;

import com.greenproject.classway.dto.*;
import com.greenproject.classway.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import lombok.AllArgsConstructor;
import java.time.Duration;

@Tag(name="ClassWay 회원 계정 관련 API", description = "회원 계정 관리 API 모듈입니다.")
@RestController
@RequestMapping("/auth")
@AllArgsConstructor
public class AuthController {
    private final AuthService authService;
    private static final String REFRESH_COOKIE = "refresh_token";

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

    private String refreshCookie(String token, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, token)
                .httpOnly(true)
                // 현재 서버가 http라 false, https로 배포할 때 true로 바꾸기
                .secure(false)
                .sameSite("Lax")
                // 로그인, 재발급, 로그아웃 요청에만 쿠키가 붙도록 경로 제한
                .path("/auth")
                .maxAge(maxAge)
                .build()
                .toString();
    }
}

package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.MyProfileResponse;
import com.greenproject.classway.dto.MyProfileUpdateRequest;
import com.greenproject.classway.dto.WithdrawalEligibilityResponse;
import com.greenproject.classway.dto.MyReservationResponse;
import com.greenproject.classway.dto.MyReviewResponse;
import com.greenproject.classway.dto.ReviewDeleteRequest;
import com.greenproject.classway.dto.ReviewWriteContextResponse;
import com.greenproject.classway.dto.ReviewWriteRequest;
import com.greenproject.classway.service.ReservationService;
import com.greenproject.classway.service.ReviewService;
import com.greenproject.classway.service.UserService;
import com.greenproject.classway.service.file.FileValidator;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.web.multipart.MultipartFile;
import com.greenproject.classway.service.WishService;
import com.greenproject.classway.service.ClassQnaService;
import com.greenproject.classway.dto.MyWishResponse;
import com.greenproject.classway.dto.WishDeleteRequest;
import com.greenproject.classway.dto.MyClassQnaResponse;
import com.greenproject.classway.dto.ClassQnaDeleteRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.greenproject.classway.dto.AlarmSettingResponse;
import com.greenproject.classway.dto.AlarmSettingUpdateRequest;
import com.greenproject.classway.dto.PasswordlessResponse;
import com.greenproject.classway.service.PasswordlessService;

/**
 * 마이페이지 API 요청을 받는 창구
 * - 마이페이지 API 주소는 /user/... 로 통일
 */
@Tag(name = "ClassWay 마이페이지 API", description = "마이페이지 관련 API 모듈입니다.")   // Swagger 화면의 그룹 이름
@RestController             // 이 클래스의 메서드가 돌려주는 값을 JSON으로 바꿔서 응답
@RequestMapping("/user")    // 이 클래스의 모든 API 주소 앞에 /user 붙음
@AllArgsConstructor         // final 필드(UserService)를 Spring이 자동으로 넣어줌
public class UserController {

    private final UserService userService;   // 실제 처리는 Service에게 맡김
    private final ReservationService reservationService;
    private final ReviewService reviewService;
    private final WishService wishService;
    private final ClassQnaService classQnaService;
    private final PasswordlessService passwordlessService;

    @Operation(summary = "내 클래스 문의 목록 조회")
    @GetMapping("/qnas")
    public ResponseEntity<ApiResponse<Page<MyClassQnaResponse>>> getMyQnas(
            @PageableDefault(size = 10) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.ok(classQnaService.getMyQnas(pageable)));
    }

    @Operation(summary = "선택한 내 클래스 문의 삭제")
    @DeleteMapping("/qnas")
    public ResponseEntity<ApiResponse<Void>> deleteMyQnas(@Valid @RequestBody ClassQnaDeleteRequest request) {
        classQnaService.deleteMyQnas(request.qnaIds());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "내 찜 목록 조회")
    @GetMapping("/wishes")
    public ResponseEntity<ApiResponse<Page<MyWishResponse>>> getMyWishes(
            @PageableDefault(size = 12) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.ok(wishService.getMyWishes(pageable)));
    }

    @Operation(summary = "선택한 내 찜 해제")
    @DeleteMapping("/wishes")
    public ResponseEntity<ApiResponse<Void>> deleteMyWishes(@Valid @RequestBody WishDeleteRequest request) {
        wishService.deleteMyWishes(request.classIds());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "내 후기 목록 조회")
    @GetMapping("/reviews")
    public ResponseEntity<ApiResponse<Page<MyReviewResponse>>> getMyReviews(
            @PageableDefault(size = 10) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.ok(reviewService.getMyReviews(pageable)));
    }

    @Operation(summary = "후기 작성 화면 정보 조회")
    @GetMapping("/reservations/{reservationId}/review")
    public ResponseEntity<ApiResponse<ReviewWriteContextResponse>> getReviewWriteContext(
            @PathVariable Integer reservationId) {
        return ResponseEntity.ok(ApiResponse.ok(reviewService.getWriteContext(reservationId)));
    }

    @Operation(summary = "내 예약 후기 작성")
    @PostMapping("/reservations/{reservationId}/review")
    public ResponseEntity<ApiResponse<Void>> writeReview(@PathVariable Integer reservationId,
            @RequestBody ReviewWriteRequest request) {
        reviewService.writeReview(reservationId, request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "선택한 내 후기 삭제")
    @DeleteMapping("/reviews")
    public ResponseEntity<ApiResponse<Void>> deleteMyReviews(@Valid @RequestBody ReviewDeleteRequest request) {
        reviewService.deleteMyReviews(request.reviewIds());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "회원 탈퇴 가능 여부 조회")
    @GetMapping("/withdraw")
    public ResponseEntity<ApiResponse<WithdrawalEligibilityResponse>> getWithdrawEligibility() {
        return ResponseEntity.ok(ApiResponse.ok(userService.getWithdrawalEligibility()));
    }

    @Operation(summary = "회원 탈퇴")
    @DeleteMapping("/withdraw")
    public ResponseEntity<ApiResponse<Void>> withdraw() {
        userService.withdraw();
        passwordlessService.cleanUpAfterWithdraw();
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @GetMapping("/profile-image")
    public ResponseEntity<Resource> getProfileImage() {
        Resource image = userService.getProfileImage();
        String detected = MediaTypeFactory.getMediaType(image.getFilename())
                .map(MediaType::toString)
                .orElse(null);
        FileValidator.SafeDownloadHeaders headers = FileValidator.resolveInlineOrAttachment(
                image.getFilename(), detected, false
        );
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(headers.mediaType())
                .header(HttpHeaders.CONTENT_DISPOSITION, headers.disposition().toString())
                .body(image);
    }

    @PostMapping(value = "/profile-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Void>> updateProfileImage(@RequestPart("image") MultipartFile image) {
        userService.updateProfileImage(image, 5L * 1024 * 1024);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @DeleteMapping("/profile-image")
    public ResponseEntity<ApiResponse<Void>> deleteProfileImage() {
        userService.deleteProfileImage();
        return ResponseEntity.ok(ApiResponse.ok());
    }
    // ==================================================
    // 회원 정보 조회 (MY-001)
    // ==================================================
    @Operation(summary = "회원 정보 조회 API",
            description = "마이페이지 회원정보 관리 화면에 표시할 프로필 이미지, 이메일, 이름, 닉네임, 연락처, 역할, 가입 방식을 반환")
    @GetMapping("/info")   // GET /user/info 요청이 오면 이 메서드 실행 (로그인 필요)
    public ResponseEntity<ApiResponse<MyProfileResponse>> getMyProfile() {
        // 1. Service에 조회 요청 (로그인 사용자 확인은 Service가 SecurityContext로 처리)
        // ※ 토큰이 없거나 잘못된 요청은 여기 오기 전에 보안 필터가 401로 막음
        MyProfileResponse result = userService.getMyProfile();

        // 2. 팀 공통 응답 형식 {success, message, data}로 감싸서 200 ok
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    // =================================================
    // 회원 정보 수정 (MY-001)
    // =================================================

    @Operation(summary = "회원 정보 수정 API",
            description = "로그인한 사용자의 닉네임, 연락처를 수정 " +
                    "(닉네임 2~10자·중복 불가, 연락처 010-1234-5678 또는 숫자만 입력, 저장은 숫자만)")
    @PatchMapping("/infoedit") // PATCH /user/infoedit: 일부 값만 수정하는 요청(로그인 필요)
    public ResponseEntity<ApiResponse<Void>> updateMyProfile(
            @Valid @RequestBody MyProfileUpdateRequest request // JSON -> DTO 변환 + 형식 검사(실패 시 400)
    ) {
        // 1. service에 수정 요청 (닉네임 중복이면 409)
        userService.updateMyProfile(request);

        // 2. 성공 응답(돌려줄 데이터 없음)
        return ResponseEntity.ok(ApiResponse.ok());
    }

    // ==================================================
    // 예약·수강 내역 조회 (MY-002)
    // ==================================================
    @Operation(summary = "예약·수강 내역 목록 조회 API",
            description = "마이페이지 예약·수강 내역 화면에서 상태 필터(ALL, UPCOMING, RUNNING, COMPLETED)별로 4건씩 페이징 조회합니다.")
    @GetMapping("/reservations")
    public ResponseEntity<ApiResponse<Page<MyReservationResponse>>> getMyReservations(
            @RequestParam(required = false, defaultValue = "ALL") String status,
            @PageableDefault(size = 4) Pageable pageable
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                reservationService.getMyReservations(status, pageable)
        ));
    }

    // ==================================================
    // 알림 설정 조회, 변경 (MY-004)
    // ==================================================
    @Operation(summary = "알림 설정 조회 API",
            description = "새 강의 컨텐츠, 문의 답변, 오프라인 수업 일정, 마케팅 알림 수신 여부를 반환")
    @GetMapping("/getAlarmSet")
    public ResponseEntity<ApiResponse<AlarmSettingResponse>> getAlarmSetting() {
        AlarmSettingResponse result = userService.getAlarmSetting();
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "알림 설정 변경 API",
            description = "토글 하나의 수신 여부를 바로 저장 (type: CLASS_CONTENT, QNA, OFFLINE_CLASS, MARKETING)")
    @PatchMapping("/alarmSet")
    public ResponseEntity<ApiResponse<Void>> updateAlarmSetting(
            @Valid @RequestBody AlarmSettingUpdateRequest request
    ) {
        userService.updateAlarmSetting(request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "Passwordless 등록 여부 조회 API", description = "마이페이지 Passwordless 표시용")
    @GetMapping("/passwordless")
    public ResponseEntity<ApiResponse<PasswordlessResponse.Status>> getPasswordlessStatus() {
        return ResponseEntity.ok(ApiResponse.ok(passwordlessService.getStatus()));
    }

    @Operation(summary = "Passwordless 등록 QR 발급 API", description = "QR과 직접 입력용 서버 주소, 등록 코드, 유효 시간(초)")
    @PostMapping("/passwordless/register")
    public ResponseEntity<ApiResponse<PasswordlessResponse.Register>> registerPasswordless() {
        return ResponseEntity.ok(ApiResponse.ok(passwordlessService.startRegister()));
    }

    @Operation(summary = "Passwordless 등록 확인 API", description = "QR 화면이 반복 호출, 앱 등록이 끝났으면 enabled true로 저장")
    @PostMapping("/passwordless/register/check")
    public ResponseEntity<ApiResponse<PasswordlessResponse.Status>> checkPasswordlessRegister() {
        return ResponseEntity.ok(ApiResponse.ok(passwordlessService.checkRegister()));
    }

    @Operation(summary = "Passwordless 해제 API", description = "인증 서버 등록을 지우고 이메일, 비밀번호 로그인으로 돌아감")
    @DeleteMapping("/passwordless")
    public ResponseEntity<ApiResponse<Void>> releasePasswordless() {
        passwordlessService.release();
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

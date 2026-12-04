package com.greenproject.classway.controller;

import com.greenproject.classway.dto.AdminMemberDetailResponse;
import com.greenproject.classway.dto.AdminMemberListResponse;
import com.greenproject.classway.dto.AdminMemberResponse;
import com.greenproject.classway.dto.AdminMemberRoleRequest;
import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.service.AdminMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "ClassWay 관리자 회원 관리 API")
@RestController
@RequestMapping("/admin/members")
@RequiredArgsConstructor
public class AdminMemberController {
    private final AdminMemberService adminMemberService;

    @Operation(summary = "회원 목록 조회", description = "이름·이메일·닉네임·연락처 검색, 권한·상태 필터와 페이지 이동")
    @GetMapping
    public ResponseEntity<ApiResponse<AdminMemberListResponse>> getMembers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) UserRole role,
            @RequestParam(required = false) UserState status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(ApiResponse.ok(adminMemberService.getMembers(keyword, role, status, page, size)));
    }

    @Operation(summary = "회원 상세 조회")
    @GetMapping("/{userId}")
    public ResponseEntity<ApiResponse<AdminMemberDetailResponse>> getMember(@PathVariable Integer userId) {
        return ResponseEntity.ok(ApiResponse.ok(adminMemberService.getMember(userId)));
    }

    @Operation(summary = "회원 권한 변경")
    @PatchMapping("/{userId}/role")
    public ResponseEntity<ApiResponse<AdminMemberResponse>> changeRole(
            @PathVariable Integer userId, @Valid @RequestBody AdminMemberRoleRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(adminMemberService.changeRole(userId, request.getRole())));
    }

    @Operation(summary = "회원 비밀번호 초기화", description = "임시 비밀번호를 발급해 저장하고 계정 소유자의 이메일로 발송합니다")
    @PostMapping("/{userId}/password-reset")
    public ResponseEntity<ApiResponse<Void>> requestPasswordReset(@PathVariable Integer userId) {
        adminMemberService.requestPasswordReset(userId);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "회원 계정 삭제", description = "회원 정보를 지우지 않고 계정을 비활성화합니다")
    @DeleteMapping("/{userId}")
    public ResponseEntity<ApiResponse<Void>> deleteMember(@PathVariable Integer userId) {
        adminMemberService.deleteMember(userId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

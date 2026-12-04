package com.greenproject.classway.controller;

import com.greenproject.classway.dto.AdminPaymentDetailResponse;
import com.greenproject.classway.dto.AdminPaymentPageResponse;
import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.service.AdminPaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "ClassWay 관리자 결제·환불 관리 API", description = "관리자 결제·환불 내역 조회 API (ADMIN-003)")
@RestController
@RequestMapping("/admin/payments")
@RequiredArgsConstructor
public class AdminPaymentController {

    private final AdminPaymentService adminPaymentService;

    @Operation(
            summary = "결제·환불 목록 조회 API",
            description = "주문 상태(ALL/PENDING/PAID/PARTIAL_REFUNDED/REFUNDED/FAILED/CANCELED/EXPIRED) 및 주문번호 키워드로 결제·환불 목록을 최신 주문일시 내림차순으로 페이징 조회합니다. 관리자만 가능"
    )
    @GetMapping
    public ResponseEntity<ApiResponse<AdminPaymentPageResponse>> getPayments(
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        AdminPaymentPageResponse result = adminPaymentService.getAdminPayments(status, keyword, page, size);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(
            summary = "결제·환불 주문 상세 조회 API",
            description = "주문번호 기준으로 결제 요약, 포함된 클래스 목록(온/오프라인 구분), 환불 처리 내역을 조회합니다. 관리자만 가능"
    )
    @GetMapping("/{orderNo}")
    public ResponseEntity<ApiResponse<AdminPaymentDetailResponse>> getPaymentDetail(
            @PathVariable String orderNo
    ) {
        AdminPaymentDetailResponse result = adminPaymentService.getAdminPaymentDetail(orderNo);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }
}

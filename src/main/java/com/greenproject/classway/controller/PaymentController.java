package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.PaymentDto.*;
import com.greenproject.classway.service.PaymentQueryService;
import com.greenproject.classway.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@Tag(name = "Payment API", description = "결제 준비, 승인, 상태 확인 및 환불 API 모듈입니다.")
@RestController
@RequestMapping("/payment")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;
    private final PaymentQueryService paymentQueryService;

    @Operation(summary = "클래스 결제 가능 상태 조회 및 주문 대기 생성 API",
               description = "결제 전 클래스 상태/잔여 정원을 검증하고 PENDING 주문을 생성하여 토스 결제용 order_no를 반환합니다.")
    @PostMapping("/ready_order")
    public ResponseEntity<ApiResponse<ReadyResponse>> readyOrder(
            @Valid @RequestBody ReadyRequest request
    ) {
        ReadyResponse response = paymentService.readyOrder(request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "토스 결제 최종 승인 API",
               description = "토스 결제창 완료 후 전달받은 paymentKey와 amount를 검증하고 토스 승인 API를 호출합니다.")
    @PostMapping("/orders_confirm")
    public ResponseEntity<ApiResponse<ConfirmResponse>> confirmOrder(
            @Valid @RequestBody ConfirmRequest request
    ) {
        ConfirmResponse response = paymentService.confirmOrder(request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "결제 상태 재확인 API",
               description = "결제 처리 중(PROCESSING) 상태인 주문에 대해 최종 승인 완료 여부를 재확인합니다.")
    @GetMapping("/orders/{order_no}/status")
    public ResponseEntity<ApiResponse<ConfirmResponse>> checkOrderStatus(
            @PathVariable("order_no") String orderNo
    ) {
        ConfirmResponse response = paymentService.checkOrderStatus(orderNo);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "정책 기반 사용자 결제 취소/환불 API",
               description = "결제 완료된 주문에 대해 취소·환불 규정을 검증한 후 토스페이먼츠 결제 취소 및 자원을 반환합니다.")
    @PostMapping("/refund_order")
    public ResponseEntity<ApiResponse<RefundResponse>> refundOrder(
            @Valid @RequestBody RefundRequest request
    ) {
        RefundResponse response = paymentService.refundOrder(request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "결제창 취소 및 대기 주문 정리 API",
               description = "사용자가 토스 결제창을 닫거나 취소했을 때 PENDING/READY 상태의 임시 주문 및 결제 데이터를 정리합니다.")
    @PostMapping("/cancel_order")
    public ResponseEntity<ApiResponse<Void>> cancelPendingOrder(
            @Valid @RequestBody CancelPendingRequest request
    ) {
        paymentService.cancelPendingOrder(request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "마이페이지 결제 내역 목록 조회 API",
               description = "조회 기간(미입력 시 최근 3개월)과 결제 상태 필터를 기준으로 8건씩 페이징 조회합니다.")
    @GetMapping("/orders")
    public ResponseEntity<ApiResponse<Page<OrderListItemResponse>>> getMyOrders(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromOrderedAt,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toOrderedAt,
            @RequestParam(required = false, defaultValue = "ALL") String status,
            @PageableDefault(size = 8) Pageable pageable
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                paymentQueryService.getMyOrders(fromOrderedAt, toOrderedAt, status, pageable)
        ));
    }

    @Operation(summary = "취소·환불 신청용 상세 주문 목록 조회 API",
               description = "이미 취소된 항목을 제외한 주문 상품 목록과 주문번호/결제일시, 항목별 환불 가능 여부/비율을 반환합니다.")
    @GetMapping("/orders/{order_no}/order_detail")
    public ResponseEntity<ApiResponse<RefundDetailResponse>> getOrderDetailForRefund(
            @PathVariable("order_no") String orderNo
    ) {
        return ResponseEntity.ok(ApiResponse.ok(paymentQueryService.getOrderDetailForRefund(orderNo)));
    }

    @Operation(summary = "상세 주문 내역 - 주문 항목 조회 API",
               description = "결제 완료(PAID) 상태인 주문 상품 목록을 4건씩 페이징 조회합니다.")
    @GetMapping("/orders/{order_no}/items")
    public ResponseEntity<ApiResponse<OrderItemsDetailResponse>> getOrderItemsDetail(
            @PathVariable("order_no") String orderNo,
            @PageableDefault(size = 4) Pageable pageable
    ) {
        return ResponseEntity.ok(ApiResponse.ok(paymentQueryService.getOrderItemsDetail(orderNo, pageable)));
    }

    @Operation(summary = "상세 주문 내역 - 상세 결제 내역 조회 API",
               description = "토스페이먼츠 단건 조회 API를 호출해 카드사/할부/승인일시 등 결제 상세 정보를 반환합니다.")
    @GetMapping("/orders/{order_no}/payment")
    public ResponseEntity<ApiResponse<PaymentDetailResponse>> getOrderPaymentDetail(
            @PathVariable("order_no") String orderNo
    ) {
        return ResponseEntity.ok(ApiResponse.ok(paymentQueryService.getOrderPaymentDetail(orderNo)));
    }

    @Operation(summary = "상세 주문 내역 - 취소·환불 내역 조회 API",
               description = "해당 주문에서 환불 완료(COMPLETED)된 내역을 3건씩 페이징 조회합니다.")
    @GetMapping("/orders/{order_no}/refunds")
    public ResponseEntity<ApiResponse<Page<RefundHistoryResponse>>> getOrderRefundHistory(
            @PathVariable("order_no") String orderNo,
            @PageableDefault(size = 3) Pageable pageable
    ) {
        return ResponseEntity.ok(ApiResponse.ok(paymentQueryService.getOrderRefundHistory(orderNo, pageable)));
    }

    @Operation(summary = "상세 주문 내역 - 영수증 조회 API",
               description = "결제 완료된 주문의 토스페이먼츠 영수증 URL을 반환합니다.")
    @GetMapping("/orders/{order_no}/receipt")
    public ResponseEntity<ApiResponse<ReceiptResponse>> getOrderReceipt(
            @PathVariable("order_no") String orderNo
    ) {
        return ResponseEntity.ok(ApiResponse.ok(paymentQueryService.getOrderReceipt(orderNo)));
    }
}

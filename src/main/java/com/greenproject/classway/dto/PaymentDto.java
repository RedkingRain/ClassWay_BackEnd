package com.greenproject.classway.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;
import org.springframework.data.domain.Page;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

public class PaymentDto {

    // [POST /payment/ready_order] 요청 DTO
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReadyRequest {
        @NotEmpty(message = "주문 상품 목록이 비어 있습니다.")
        @Size(max = 20, message = "한 번에 최대 20개 항목까지 주문할 수 있습니다.")
        @Valid
        private List<@NotNull(message = "주문 상품 항목이 비어 있습니다.") ItemRequest> items;

        private Integer userCouponId;
        private Integer usePoint = 0;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ItemRequest {
        @NotNull(message = "클래스 ID는 필수입니다.")
        private Integer classId;

        private Integer scheduleId; // 오프라인인 경우 필수

        @NotNull(message = "수량은 필수입니다.")
        @Min(value = 1, message = "수량은 1 이상이어야 합니다.")
        @Max(value = 10, message = "항목당 최대 수량은 10명입니다.")
        private Integer quantity;

        private Integer price;
        private Integer pointDiscount;
        private Integer couponDiscount;
        private Integer finalItemPrice;
    }

    // [POST /payment/ready_order] 응답 DTO (토스 결제창 연동용)
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ReadyResponse {
        private String orderNo;         // 토스 SDK orderId
        private String orderName;       // 토스 SDK orderName
        private Integer amount;          // 토스 SDK amount (최종 결제 금액)
        private String customerName;
        private String customerEmail;
    }

    // [POST /payment/orders_confirm] 요청 DTO
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConfirmRequest {
        @NotNull(message = "paymentKey는 필수입니다.")
        private String paymentKey;

        @NotNull(message = "order_no는 필수입니다.")
        private String order_no;

        @NotNull(message = "결제 금액은 필수입니다.")
        private Integer amount;
    }

    // [POST /payment/orders_confirm] 및 [GET /payment/orders/{order_no}/status] 공통 응답 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ConfirmResponse {
        private String orderNo;
        private String orderName;
        private Integer amount;
        // status: COMPLETED, RESERVATION_FAILED, PAYMENT_FAILED, PROCESSING, EXPIRED
        private String status;
        private String paymentMethod;     // 예: "신용카드 (국민 ****1234)"
        private String reservationStatus; // 예: "예약 확정"
        private String receiptUrl;        // 영수증 주소
        private String approvedAt;        // 승인 일시
        private String cancelStatus;      // 취소 상태 ("취소 완료")
        private String message;           // 안내 메시지
        private String errorCode;         // 에러 코드
        private String errorMessage;       // 에러 상세 메시지
        private String paymentStatus;     // "처리 중"
    }

    // 토스페이먼츠 승인 및 단건 조회 응답 매핑 DTO
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TossApproveResponse {
        private String paymentKey;
        private String orderId;
        private String status;
        private String method;
        private Integer totalAmount;
        private Integer balanceAmount;            // 취소 후 남은 잔여 취소 가능 금액
        private String lastTransactionKey;        // 마지막 거래 키
        private String approvedAt;
        private TossReceipt receipt;
        private TossCard card;
        private TossEasyPay easyPay;
        private TossFailure failure;
        private String code;                      // 토스 오류 응답 최상위 에러 코드 (예: ALREADY_PROCESSED_PAYMENT)
        private String message;                   // 토스 오류 응답 최상위 에러 메시지
        private List<TossCancelResponse.TossCancelDetail> cancels; // 취소 이력 목록

        @Getter @Setter @NoArgsConstructor @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        public static class TossReceipt {
            private String url;
        }

        @Getter @Setter @NoArgsConstructor @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        public static class TossCard {
            private String issuerCode;
            private String number;
            private String cardType;
            private String ownerType;
            private Integer installmentPlanMonths; // 토스 응답의 할부 개월 수 (0: 일시불, N: N개월)
        }

        @Getter @Setter @NoArgsConstructor @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        public static class TossEasyPay {
            private String provider;
            private Integer amount;
            private Integer discountAmount;
        }

        @Getter @Setter @NoArgsConstructor @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        public static class TossFailure {
            private String code;
            private String message;
        }
    }

    // 토스페이먼츠 결제 취소 API 응답 DTO
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TossCancelResponse {
        private String paymentKey;
        private String status;
        private String orderId;
        private String method;
        private TossApproveResponse.TossCard card;
        private TossApproveResponse.TossEasyPay easyPay;
        private List<TossCancelDetail> cancels;

        @Getter @Setter @NoArgsConstructor @AllArgsConstructor
        @JsonIgnoreProperties(ignoreUnknown = true)
        public static class TossCancelDetail {
            private String transactionKey;      // 취소 건별 고유 거래 키
            private Integer cancelAmount;       // 취소된 금액
            private String cancelReason;        // 취소 사유
            private Integer refundableAmount;   // 취소 후 남은 잔여 금액
            private String canceledAt;          // 취소 일시
            private String cancelStatus;        // 취소 상태 ("DONE" 등)
        }
    }

    // [POST /payment/cancel_order] 요청 DTO
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CancelPendingRequest {
        @NotNull(message = "order_no는 필수입니다.")
        private String order_no;
    }

    // [POST /payment/refund_order] 요청 DTO
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RefundRequest {
        @NotNull(message = "order_no는 필수입니다.")
        private String order_no;

        // 특정 강의 1개만 골라 부분 취소할 때 전달 (생략 시 전체 또는 order_item_ids 기준)
        private Integer order_item_id;

        // 여러 강의 중 특정 강의들만 골라 부분 취소할 때 전달 (order_item_id, order_item_ids 모두 생략 시 주문 내 결제완료 강의 전체 취소)
        private List<Integer> order_item_ids;

        private String reason = "고객 요청에 의한 결제 취소";

        public RefundRequest(String order_no, String reason) {
            this.order_no = order_no;
            this.reason = reason;
        }
    }

    // [POST /payment/refund_order] 응답 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RefundResponse {
        private String orderNo;
        private String orderName;                   // 환불된 강의명
        private List<Integer> refundedOrderItemIds; // 이번에 환불 처리된 order_item_id 목록
        private Integer refundAmount;               // 환불 금액
        private Integer refundRate;                 // 100 또는 50
        private String refundMethod;                // 환불 수단 (예: "신용카드 (국민 1234****5678)")
        private String status;                      // "REFUNDED" 또는 "PARTIAL_REFUNDED"
        private String cancelStatus;                // 토스 취소 처리 상태 ("DONE" 등)
        private String canceledAt;                  // 취소 완료 일시
        private String message;
    }

    // =========================================================================
    // 마이페이지 결제 내역 / 상세 주문 / 취소·환불 조회용 DTO
    // =========================================================================

    // [GET /payment/orders] 결제 내역 목록 단건 응답 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class OrderListItemResponse {
        private LocalDateTime orderedAt;  // 결제(주문) 일시
        private String orderNo;           // 주문 번호
        private Integer finalAmount;      // 최종 결제 금액
        private String status;            // 주문 상태 (PAID, PARTIAL_REFUNDED, REFUNDED)
        private String orderName;         // 대표 주문명 (예: "마카롱 만들기 외 1건")
        private String orderType;         // 짧은 결제 수단명 (예: "카드", "간편결제", "계좌이체")
        private LocalDateTime canceledAt; // 최근 환불 완료 일시 (미취소 건은 null)
        private String thumbnailUrl;      // 대표 클래스 썸네일 이미지 URL
    }

    // [GET /payment/orders/{order_no}/order_detail] 취소·환불 신청용 주문 요약 + 상품 목록 응답 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RefundDetailResponse {
        private String orderNo;
        private LocalDateTime orderedAt;
        private List<RefundDetailItemResponse> items;
    }

    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RefundDetailItemResponse {
        private Integer orderItemId;        // 주문 상품 번호 (부분 취소 요청 시 식별자)
        private String status;              // 주문 상품 상태 (PAID)
        private String thumbnailUrl;        // 강의 배너(썸네일) 이미지
        private String classTitle;          // 강의명
        private String classType;           // 강의 타입 (ONLINE / OFFLINE)
        private ClassDetailInfo classDetail;// 온라인/오프라인별 상세 정보
        private Integer finalItemPrice;     // 강의 최종 결제 금액
        private boolean refundable;         // 환불 가능 여부
        private Integer refundRate;         // 예상 환불 비율 (100, 50, 0)
        private String nonRefundableReason; // 환불 불가 시 사유 메시지 (가능하면 null)
        private Integer pointDiscount;      // 적용된 포인트 금액 (미개발 상태 -> 0)
        private Integer couponDiscount;     // 적용된 쿠폰 할인 금액 (미개발 상태 -> 0)
        private Integer pointSave;          // 적립 포인트 (미개발 상태 -> 0)
    }

    // 온라인/오프라인 강의 상세 정보 공용 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ClassDetailInfo {
        private Long lectureCount;             // 온라인: VOD 총 강의 수
        private Integer accessDays;            // 온라인: 수강 가능 일수 (null이면 기간 제한 없음)
        private LocalDateTime scheduleStartAt; // 오프라인: 수업 시작 일시
        private LocalTime runningTime;         // 오프라인: 수업 진행 시간
        private String address;                // 오프라인: 수업 장소 주소
        private String region;                 // 오프라인: 지역명
        private Integer quantity;              // 인원 수 (옵션 미구현으로 quantity만 제공)
    }

    // [GET /payment/orders/{order_no}/items] 상세 주문 내역 - 주문 요약 및 항목 페이징 응답 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class OrderItemsDetailResponse {
        private LocalDateTime orderedAt;
        private String orderNo;
        private String orderStatus;
        private Integer totalAmount;    // 총 상품 금액
        private Integer couponDiscount; // 주문 전체 쿠폰 할인
        private Integer pointUsed;      // 주문 전체 포인트 사용
        private Integer finalAmount;    // 최종 결제 금액
        private Page<OrderItemSummary> items; // 주문 강의 목록 (한 페이지 4건)
    }

    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class OrderItemSummary {
        private Integer orderItemId;
        private Integer classId;            // 클래스 ID (상세 페이지 이동 등 활용)
        private String status;              // PAID
        private String classType;
        private String classTitle;
        private String thumbnailUrl;
        private ClassDetailInfo classDetail;
        private Integer finalItemPrice;
    }

    // [GET /payment/orders/{order_no}/payment] 상세 결제 내역 응답 DTO (토스 조회 기반)
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class PaymentDetailResponse {
        private String paymentMethod;  // 예: "신용카드 (국민 ****1234)"
        private String installment;    // 예: "일시불", "3개월"
        private String approvedAt;     // 토스 승인 일시
        private String paymentResult;  // 예: "승인 완료", "승인 취소", "부분 취소"
    }

    // [GET /payment/orders/{order_no}/refunds] 취소·환불 내역 응답 DTO (한 페이지 3건)
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RefundHistoryResponse {
        private String classTitle;        // 취소 클래스명
        private LocalDateTime requestedAt;// 취소 신청 일시
        private LocalDateTime processedAt;// 취소 처리(환불 완료) 일시
        private String reason;            // 취소 사유
        private Integer cancelAmount;     // 원래 상품 결제 금액 (orderItem.finalItemPrice)
        private Integer refundAmount;     // 실제 환불 금액 (환불율 반영)
        private Integer refundRate;       // 적용된 환불율 (100 또는 50)
        private String refundStatus;      // 환불 처리 상태 ("환불 완료")
    }

    // [GET /payment/orders/{order_no}/receipt] 영수증 조회 응답 DTO
    @Getter
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ReceiptResponse {
        private String receiptUrl; // 토스페이먼츠 영수증 URL (거래명세서는 미사용)
    }
}

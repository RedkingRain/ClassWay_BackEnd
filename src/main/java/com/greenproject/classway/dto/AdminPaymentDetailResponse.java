package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
@AllArgsConstructor
public class AdminPaymentDetailResponse {

    private final OrderSummary orderSummary;
    private final List<OrderItemInfo> orderItems;
    private final List<RefundHistoryInfo> refundHistories;

    @Getter
    @Builder
    @AllArgsConstructor
    public static class OrderSummary {
        private final String orderNo;
        private final String status;
        private final String buyerName;
        private final String paymentMethod;
        private final LocalDateTime paidAt;
        private final String failReason;
        private final int totalOrderAmount;
        private final int discountAmount;
        private final int paidAmount;
        private final int totalRefundedAmount;
        private final int remainingAmount;
    }

    @Getter
    @Builder
    @AllArgsConstructor
    public static class OrderItemInfo {
        private final Integer orderItemId;
        private final String classTitle;
        private final String classType;
        private final LocalDateTime scheduleAt;
        private final int paidAmount;
        private final String itemStatus;
    }

    @Getter
    @Builder
    @AllArgsConstructor
    public static class RefundHistoryInfo {
        private final Integer refundId;
        private final String targetClassTitle;
        private final LocalDateTime refundedAt;
        private final String appliedPolicyText;
        private final int refundRate;
        private final int refundAmount;
        private final String cancelReason;
    }
}

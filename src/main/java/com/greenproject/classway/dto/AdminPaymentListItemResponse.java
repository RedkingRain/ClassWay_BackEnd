package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
@AllArgsConstructor
public class AdminPaymentListItemResponse {
    private final String orderNo;
    private final String buyerName;
    private final String representativeClassName;
    private final int totalClassCount;
    private final int paidAmount;
    private final LocalDateTime latestRefundedAt;
    private final String status;
}

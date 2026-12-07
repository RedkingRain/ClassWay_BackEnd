package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Getter
@Builder
@AllArgsConstructor
public class AdminPaymentPageResponse {
    private final long totalCount;
    private final int page;
    private final int size;
    private final int totalPages;
    private final List<AdminPaymentListItemResponse> items;
}

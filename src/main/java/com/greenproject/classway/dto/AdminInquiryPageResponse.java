package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.data.domain.Page;

@AllArgsConstructor
@Getter
public class AdminInquiryPageResponse {
    private final long totalCount;
    private final long waitingCount;
    private final long answeredCount;
    private final Page<AdminInquiryListResponse> inquiries;
}

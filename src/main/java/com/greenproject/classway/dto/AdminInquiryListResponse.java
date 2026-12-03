package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@AllArgsConstructor
@Getter
public class AdminInquiryListResponse {
    private final Integer inquiryId;
    private final String status;       // WAITING, ANSWERED
    private final String category;     // PAYMENT, RESERVATION, ACCOUNT, TUTOR, ETC
    private final String nickname;     // 문의 등록 사용자 닉네임
    private final LocalDateTime createdAt;
    private final String title;
    private final String content;
    private final String answer;       // 미답변 시 null
    private final List<InquiryFileItem> files;

    @AllArgsConstructor
    @Getter
    public static class InquiryFileItem {
        private final Integer fileId;
        private final String fileName;
        private final String fileUrl;  // "/inquiries/{inquiryId}/files/{fileId}"
    }
}

package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public class AdminInquiryAnswerResponse {
    private final Integer inquiryId;
    private final String status;   // ANSWERED
    private final String answer;
}

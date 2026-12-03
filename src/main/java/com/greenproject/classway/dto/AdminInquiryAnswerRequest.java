package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@NoArgsConstructor
@Getter
@Setter
public class AdminInquiryAnswerRequest {
    @NotBlank(message = "답변 내용을 입력해주세요.")
    private String answer;
}

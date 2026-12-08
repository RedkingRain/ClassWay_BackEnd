package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotBlank;

public record TutorQnaAnswerRequest(@NotBlank(message = "답변 내용을 입력해주세요.") String answer) {
}

package com.greenproject.classway.dto;

import java.time.LocalDateTime;

public record MyClassQnaResponse(Integer qnaId, Integer classId, String classTitle,
                                 String question, boolean isSecret, String answer,
                                 LocalDateTime createdAt, LocalDateTime answeredAt) {
}

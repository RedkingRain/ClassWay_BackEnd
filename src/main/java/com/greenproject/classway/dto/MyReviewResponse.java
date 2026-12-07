package com.greenproject.classway.dto;

import java.time.LocalDateTime;

public record MyReviewResponse(
        Integer reviewId,
        Integer classId,
        String classTitle,
        Byte rating,
        String content,
        LocalDateTime createdAt
) {}

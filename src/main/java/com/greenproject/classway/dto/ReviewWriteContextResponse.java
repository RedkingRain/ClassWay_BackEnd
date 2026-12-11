package com.greenproject.classway.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record ReviewWriteContextResponse(
        Integer reservationId,
        String classTitle,
        String classType,
        String thumbnailUrl,
        LocalDateTime startAt,
        String region,
        String tutorName,
        boolean hasReview,
        boolean reviewAvailable,
        LocalDate reviewAvailableDate
) {}

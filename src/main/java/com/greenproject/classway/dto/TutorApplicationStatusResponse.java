package com.greenproject.classway.dto;

import java.time.LocalDateTime;
import java.util.List;

public record TutorApplicationStatusResponse(String status, LocalDateTime appliedAt,
        LocalDateTime processedAt, String rejectReason, String career, List<String> fileNames) {
}

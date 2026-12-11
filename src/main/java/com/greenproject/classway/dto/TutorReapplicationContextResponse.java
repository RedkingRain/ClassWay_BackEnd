package com.greenproject.classway.dto;

import java.util.List;

public record TutorReapplicationContextResponse(String career, String rejectReason, List<AttachedFile> files) {
    public record AttachedFile(Integer fileId, String fileName, Long size) {
    }
}

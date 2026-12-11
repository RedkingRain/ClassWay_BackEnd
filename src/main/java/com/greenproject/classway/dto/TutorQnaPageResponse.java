package com.greenproject.classway.dto;

import org.springframework.data.domain.Page;

import java.time.LocalDateTime;

public record TutorQnaPageResponse(long waitingCount, long classWaitingCount,
                                   long lectureWaitingCount, Page<QnaItem> qnas) {
    public record QnaItem(Integer qnaId, Integer classId, String classTitle,
                          Integer lectureId, String lectureTitle, String writerNickname,
                          boolean secret, String question, String answer,
                          LocalDateTime createdAt, LocalDateTime answeredAt) {
    }
}

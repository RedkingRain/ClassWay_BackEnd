package com.greenproject.classway.dto;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Builder
public class MyReservationResponse {
    private Integer reservationId;
    private Integer classId;
    private String orderNo;
    private Integer orderItemId;
    private String title;
    private String thumbnailUrl;
    private String classType;
    private String studyStatus;          // READY, POSSIBLE, RUNNING, COMPLETED
    private Boolean isExpired;           // 온라인 수강 기한 만료 여부
    private Boolean refundable;
    private LocalDateTime paidAt;

    // 오프라인 전용 (온라인은 null)
    private LocalDateTime startAt;
    private String region;
    private Integer quantity;

    // 온라인 전용 (오프라인은 null)
    private Long lectureCount;

    // 공지 및 후기
    private Long newNoticeCount;
    private Boolean hasReview;
    private Boolean reviewAvailable;
    private LocalDate reviewAvailableDate;
}

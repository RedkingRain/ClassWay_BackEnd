package com.greenproject.classway.dto;

import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ScheduleStatus;

import java.time.LocalDateTime;
import java.util.List;

public record TutorScheduleResponse(Integer classId, String title, String thumbnailUrl,
                                    String address, ClassStatus classStatus, List<ScheduleItem> schedules) {
    public record ScheduleItem(Integer scheduleId, LocalDateTime startAt, Integer runningMinutes,
                               Integer capacity, Integer reservedCount, ScheduleStatus status) {
    }
}

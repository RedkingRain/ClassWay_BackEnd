package com.greenproject.classway.dto;

import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.ReservationStatus;

import java.time.LocalDateTime;
import java.util.List;

public record TutorStudentListResponse(Integer classId, ClassType classType, Integer scheduleId,
                                       int totalCount, List<StudentItem> students) {
    public record StudentItem(Integer reservationId, String name, Integer quantity, String phone,
                              LocalDateTime reservedAt, ReservationStatus reservationStatus,
                              OrderItemStatus orderItemStatus) {
    }
}

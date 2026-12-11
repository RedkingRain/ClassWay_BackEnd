package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorClassDetailResponse;
import com.greenproject.classway.dto.TutorStudentListResponse;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.ReservationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class TutorStudentService {
    private final TutorClassService tutorClassService;
    private final ClassScheduleRepository classScheduleRepository;
    private final ReservationRepository reservationRepository;

    @Transactional(readOnly = true)
    public TutorStudentListResponse getStudents(Integer classId, Integer scheduleId, String status,
                                                String name, String email) {
        TutorClassDetailResponse detail = tutorClassService.getTutorClassDetail(classId, email);
        if (detail.getClassType() == ClassType.OFFLINE) {
            if (scheduleId == null) {
                throw new InvalidStateException("조회할 회차를 선택해 주세요.");
            }
            ClassSchedule schedule = classScheduleRepository.findById(scheduleId)
                    .orElseThrow(() -> new ResourceNotFoundException("회차를 찾을 수 없습니다."));
            if (!schedule.getClazz().getClassId().equals(classId)) {
                throw new ResourceNotFoundException("회차를 찾을 수 없습니다.");
            }
        } else if (scheduleId != null) {
            throw new InvalidStateException("온라인 클래스에는 회차를 지정할 수 없습니다.");
        }

        ReservationStatus targetStatus = parseStatus(status);
        String keyword = name == null || name.isBlank() ? null : name.trim();
        List<TutorStudentListResponse.StudentItem> students = reservationRepository
                .findTutorStudents(classId, scheduleId, targetStatus, keyword).stream()
                .map(this::toItem).toList();
        return new TutorStudentListResponse(classId, detail.getClassType(), scheduleId,
                students.size(), students);
    }

    private ReservationStatus parseStatus(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) return null;
        try {
            return ReservationStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidStateException("조회할 수 없는 예약 상태입니다.");
        }
    }

    private TutorStudentListResponse.StudentItem toItem(Reservation reservation) {
        return new TutorStudentListResponse.StudentItem(reservation.getReservationId(),
                reservation.getUser().getName(), reservation.getOrderItem().getQuantity(),
                reservation.getUser().getPhone(), reservation.getReservedAt(), reservation.getStatus(),
                reservation.getOrderItem().getStatus());
    }
}

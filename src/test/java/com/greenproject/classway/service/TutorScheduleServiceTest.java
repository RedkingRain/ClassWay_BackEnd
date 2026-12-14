package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorClassDetailResponse;
import com.greenproject.classway.dto.TutorScheduleSaveRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TutorScheduleServiceTest {
    private final TutorClassService classService = mock(TutorClassService.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final ClassScheduleRepository schedules = mock(ClassScheduleRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TutorScheduleService service = new TutorScheduleService(classService, classes, schedules,
            mock(OrderItemRepository.class), events);

    @Test
    void cancellationOnClassDayIsRejectedEvenBeforeStart() {
        ClassSchedule schedule = schedule(LocalDate.now(ZoneId.of("Asia/Seoul")).atTime(23, 0));
        prepare(schedule);

        assertThrows(InvalidStateException.class, () -> service.saveChanges(7, "tutor@example.com", cancelRequest()));
        assertEquals(ScheduleStatus.OPEN, schedule.getStatus());
        verify(events, never()).publishEvent(any(TutorScheduleCanceledEvent.class));
    }

    @Test
    void futureCancellationPublishesRefundEvent() {
        ClassSchedule schedule = schedule(LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1).atTime(14, 0));
        prepare(schedule);

        service.saveChanges(7, "tutor@example.com", cancelRequest());

        assertEquals(ScheduleStatus.CANCELED, schedule.getStatus());
        verify(events).publishEvent(new TutorScheduleCanceledEvent(12));
    }

    @Test
    void duplicateBatchActionsAreRejectedBeforeAnyScheduleChanges() {
        ClassSchedule schedule = schedule(LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1).atTime(14, 0));
        prepare(schedule);
        TutorScheduleSaveRequest request = new TutorScheduleSaveRequest(List.of(),
                List.of(new TutorScheduleSaveRequest.CapacityChange(12, 20),
                        new TutorScheduleSaveRequest.CapacityChange(12, 30)), List.of(), List.of());

        assertThrows(InvalidStateException.class, () -> service.saveChanges(7, "tutor@example.com", request));
        verify(schedules, never()).flush();
    }

    @Test
    void capacityAndCancelCannotTargetSameSchedule() {
        ClassSchedule schedule = schedule(LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(1).atTime(14, 0));
        prepare(schedule);
        TutorScheduleSaveRequest request = new TutorScheduleSaveRequest(List.of(),
                List.of(new TutorScheduleSaveRequest.CapacityChange(12, 20)), List.of(12), List.of());

        assertThrows(InvalidStateException.class, () -> service.saveChanges(7, "tutor@example.com", request));

        assertEquals(ScheduleStatus.OPEN, schedule.getStatus());
        verify(events, never()).publishEvent(any(TutorScheduleCanceledEvent.class));
        verify(schedules, never()).flush();
    }

    private TutorScheduleSaveRequest cancelRequest() {
        return new TutorScheduleSaveRequest(List.of(), List.of(), List.of(12), List.of());
    }

    private void prepare(ClassSchedule schedule) {
        when(classService.getTutorClassDetail(7, "tutor@example.com"))
                .thenReturn(TutorClassDetailResponse.builder().classId(7).classType(ClassType.OFFLINE).build());
        when(classes.findByIdWithLock(7)).thenReturn(Optional.of(schedule.getClazz()));
        when(schedules.findByIdWithLock(12)).thenReturn(Optional.of(schedule));
    }

    private ClassSchedule schedule(LocalDateTime startAt) {
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(7);
        clazz.setStatus(ClassStatus.PUBLISHED);
        ClassSchedule schedule = new ClassSchedule();
        schedule.setScheduleId(12);
        schedule.setClazz(clazz);
        schedule.setStartAt(startAt);
        schedule.setRunningTime(LocalTime.of(1, 0));
        schedule.setStatus(ScheduleStatus.OPEN);
        return schedule;
    }
}

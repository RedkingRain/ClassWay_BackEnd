package com.greenproject.classway.scheduler;

import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.repository.ClassScheduleRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TutorScheduleCompletionSchedulerTest {
    private final ClassScheduleRepository repository = mock(ClassScheduleRepository.class);
    private final TutorScheduleCompletionScheduler scheduler = new TutorScheduleCompletionScheduler(repository);

    @Test
    void onlyFinishedSessionsBecomeDone() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        ClassSchedule finished = schedule(1, now.minusHours(3), LocalTime.of(2, 0));
        ClassSchedule ongoing = schedule(2, now.minusMinutes(5), LocalTime.of(1, 0));
        when(repository.findByStatusInAndStartAtBefore(anyList(), any())).thenReturn(List.of(finished, ongoing));
        when(repository.findByIdWithLock(1)).thenReturn(Optional.of(finished));
        when(repository.findByIdWithLock(2)).thenReturn(Optional.of(ongoing));

        scheduler.completeFinishedSchedules();

        assertEquals(ScheduleStatus.DONE, finished.getStatus());
        assertEquals(ScheduleStatus.OPEN, ongoing.getStatus());
    }

    private ClassSchedule schedule(int id, LocalDateTime startAt, LocalTime duration) {
        ClassSchedule schedule = new ClassSchedule();
        schedule.setScheduleId(id);
        schedule.setStartAt(startAt);
        schedule.setRunningTime(duration);
        schedule.setStatus(ScheduleStatus.OPEN);
        return schedule;
    }
}

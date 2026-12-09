package com.greenproject.classway.scheduler;

import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.repository.ClassScheduleRepository;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

@Component
@RequiredArgsConstructor
public class TutorScheduleCompletionScheduler {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private final ClassScheduleRepository scheduleRepository;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "TutorScheduleCompletionScheduler_complete", lockAtMostFor = "50s")
    @Transactional
    public void completeFinishedSchedules() {
        LocalDateTime now = LocalDateTime.now(KST);
        for (ClassSchedule candidate : scheduleRepository.findByStatusInAndStartAtBefore(
                List.of(ScheduleStatus.OPEN, ScheduleStatus.FULL), now)) {
            ClassSchedule schedule = scheduleRepository.findByIdWithLock(candidate.getScheduleId()).orElse(null);
            if (schedule == null || (schedule.getStatus() != ScheduleStatus.OPEN
                    && schedule.getStatus() != ScheduleStatus.FULL)) continue;
            LocalTime duration = schedule.getRunningTime();
            LocalDateTime endAt = duration == null ? schedule.getStartAt()
                    : schedule.getStartAt().plusHours(duration.getHour()).plusMinutes(duration.getMinute());
            if (!endAt.isAfter(now)) schedule.setStatus(ScheduleStatus.DONE);
        }
    }
}

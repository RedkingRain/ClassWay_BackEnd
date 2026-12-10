package com.greenproject.classway.scheduler;

import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.service.AlarmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class OfflineClassAlarmScheduler {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter START_FORMAT = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private final ReservationRepository reservationRepository;
    private final AlarmService alarmService;

    // lockAtLeastFor: 빨리 끝나도 5분은 잠가 둬서, 조금 늦은 다른 서버가 다시 보내지 않게
    @Scheduled(cron = "0 0 10 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "OfflineClassAlarmScheduler_sendTomorrowAlarms", lockAtLeastFor = "5m", lockAtMostFor = "30m")
    public void sendTomorrowAlarms() {
        LocalDateTime from = LocalDate.now(SEOUL).plusDays(1).atStartOfDay();
        LocalDateTime to = from.plusDays(1);
        List<Reservation> reservations = reservationRepository.findOfflineClassAlarmTargets(from, to);
        // 같은 회차를 두 번 예약해도 알림은 회차당 한 번
        Set<String> sentKeys = new HashSet<>();

        for (Reservation reservation : reservations) {
            String key = reservation.getUser().getId() + "-" + reservation.getSchedule().getScheduleId();
            if (sentKeys.contains(key)) {
                continue;
            }
            // 클래스 제목이 길어 100자에서 잘려도 날짜와 시각은 남도록 앞에 둠
            String title = "내일 " + reservation.getSchedule().getStartAt().format(START_FORMAT)
                    + " [" + reservation.getClazz().getTitle() + "] 수업이 있습니다.";
            try {
                alarmService.send(reservation.getUser(), AlarmType.CLASS, title, "/my/classes");
                // 보낸 뒤에 기록해야 실패하면 같은 회차의 다음 예약으로 한 번 더 시도함
                sentKeys.add(key);
            } catch (Exception e) {
                log.error("수업 하루 전 알림 실패 - reservationId={}", reservation.getReservationId(), e);
            }
        }
    }
}
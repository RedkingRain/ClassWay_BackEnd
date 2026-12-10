package com.greenproject.classway.event;

import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.service.AlarmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class ClassContentAlarmEventListener {
    private final AlarmService alarmService;

    // 강의, 게시물 저장이 확정된 뒤에 보내서 알림이 실패해도 글은 취소되지 않음
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleClassContentCreated(ClassContentCreatedEvent event) {
        for (Integer receiverId : event.getReceiverIds()) {
            try {
                alarmService.createAlarm(receiverId, AlarmType.CLASS, event.getTitle(), event.getLinkUrl());
            } catch (Exception e) {
                log.error("컨텐츠 알림 실패 - classId={}, receiverId={}", event.getClassId(), receiverId, e);
            }
        }
    }
}
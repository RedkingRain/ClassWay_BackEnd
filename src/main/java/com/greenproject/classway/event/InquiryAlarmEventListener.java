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
public class InquiryAlarmEventListener {
    private static final String INQUIRY_LINK_URL = "/my/posts/inquiries";

    private final AlarmService alarmService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleInquiryAnswered(InquiryAnsweredEvent event) {
        // 1. 등록/수정 여부에 따라 알림 문구 분기
        String title = event.isUpdate()
                ? "1:1 문의 답변이 수정되었습니다."
                : "1:1 문의에 답변이 등록되었습니다.";

        // 2. 답변 트랜잭션이 최종 Commit된 뒤 독립 트랜잭션으로 alarms 테이블에 INSERT
        //    - 알림 저장 실패가 이미 커밋된 답변 API 응답(200 OK)을 500 에러로 만들지 않도록 예외 방어
        try {
            alarmService.createAlarm(
                    event.getReceiverId(),
                    AlarmType.QNA,
                    title,
                    INQUIRY_LINK_URL
            );
        } catch (Exception e) {
            log.error("문의 답변 알림 등록 실패 - receiverId={}, isUpdate={}",
                    event.getReceiverId(), event.isUpdate(), e);
        }
    }
}

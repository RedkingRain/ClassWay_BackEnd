package com.greenproject.classway.scheduler;

import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.service.TutorScheduleCanceledEvent;
import com.greenproject.classway.service.TutorScheduleRefundService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class TutorScheduleRefundScheduler {
    private final OrderItemRepository orderItemRepository;
    private final TutorScheduleRefundService refundService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onScheduleCanceled(TutorScheduleCanceledEvent event) {
        refundItems(orderItemRepository.findPaidCanceledScheduleItems(event.scheduleId()));
    }

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "TutorScheduleRefundScheduler_retry", lockAtLeastFor = "15s", lockAtMostFor = "50s")
    public void retryIncompleteRefunds() {
        refundItems(orderItemRepository.findPaidCanceledScheduleItems(null));
    }

    private void refundItems(List<OrderItem> items) {
        for (OrderItem item : items) {
            try {
                refundService.refundCanceledSchedule(item.getOrderItemId());
            } catch (Exception e) {
                log.error("강사 회차 취소 환불 재시도 필요: orderItemId={}", item.getOrderItemId(), e);
            }
        }
    }
}

package com.greenproject.classway.scheduler;

import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.service.AdminClassRefundService;
import com.greenproject.classway.service.AdminClassStoppedEvent;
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
public class AdminClassRefundScheduler {
    private final OrderItemRepository orderItemRepository;
    private final AdminClassRefundService refundService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onClassStopped(AdminClassStoppedEvent event) {
        refundItems(orderItemRepository.findPaidStoppedItems(event.classId()));
    }

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "AdminClassRefundScheduler_retry", lockAtLeastFor = "15s", lockAtMostFor = "50s")
    public void retryIncompleteRefunds() {
        refundItems(orderItemRepository.findPaidStoppedItems(null));
    }

    private void refundItems(List<OrderItem> items) {
        for (OrderItem item : items) {
            try {
                refundService.refundFutureReservation(item.getOrderItemId());
            } catch (Exception e) {
                log.error("관리자 판매 중지 환불 재시도 필요: orderItemId={}", item.getOrderItemId(), e);
            }
        }
    }
}

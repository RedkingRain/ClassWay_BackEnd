package com.greenproject.classway.scheduler;

import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderExpirationScheduler {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "OrderExpirationScheduler_scheduleTasks", lockAtLeastFor = "15s", lockAtMostFor = "50s")
    public void scheduleTasks() {
        // 1. 10분 유효시간 만료된 PENDING 대기 주문 정리
        cleanupExpiredOrders();

        // 2. 사용자가 창을 닫아버린 IN_PROGRESS(처리 중 지연) 주문 토스 자동 동기화
        syncPendingInProgressOrders();

        // 3. 정원 초과 자동 환불이 즉시 DONE되지 않은 건(AUTO_CANCEL_RETRY_NEEDED) 재호출
        retryPendingAutoCancels();
    }

    @Transactional
    public void cleanupExpiredOrders() {
        // DB 서버 시간(CURRENT_TIMESTAMP) 기준으로 10분이 만료된 PENDING 주문 조회
        List<Order> expiredOrders = orderRepository.findExpiredOrdersByDbTime(OrderStatus.PENDING);

        if (expiredOrders.isEmpty()) {
            return;
        }

        for (Order order : expiredOrders) {
            Order lockedOrder = orderRepository.findByOrderNoWithLock(order.getOrderNo()).orElse(null);
            if (lockedOrder == null || lockedOrder.getStatus() != OrderStatus.PENDING) {
                continue;
            }

            Payment payment = paymentRepository.findByOrder(lockedOrder).orElse(null);
            // READY 상태가 아닌 결제(IN_PROGRESS, DONE 등)는 만료 스킵
            if (payment != null && payment.getStatus() != PaymentStatus.READY) {
                continue;
            }

            // 1. 주문 상태 EXPIRED
            lockedOrder.setStatus(OrderStatus.EXPIRED);
            orderRepository.save(lockedOrder);

            // 2. 주문 상품 상태 EXPIRED (오프라인 정원 자동 반환)
            List<OrderItem> items = orderItemRepository.findByOrder(lockedOrder);
            for (OrderItem item : items) {
                item.setStatus(OrderItemStatus.EXPIRED);
            }
            orderItemRepository.saveAll(items);

            // 3. 결제 상태 ABORTED
            if (payment != null) {
                payment.setStatus(PaymentStatus.ABORTED);
                payment.setFailReason("ORDER_EXPIRED");
                paymentRepository.save(payment);
            }

            log.info("[OrderExpirationScheduler] 10분 유효시간 만료 주문 처리 완료: orderNo={}", lockedOrder.getOrderNo());
        }
    }

    public void syncPendingInProgressOrders() {
        List<Payment> inProgressPayments = paymentRepository.findByStatusWithOrder(PaymentStatus.IN_PROGRESS);
        if (inProgressPayments.isEmpty()) {
            return;
        }

        log.info("[OrderExpirationScheduler] 처리 중(IN_PROGRESS) 주문 {}건 발견 -> 토스 자동 동기화 시작", inProgressPayments.size());
        for (Payment payment : inProgressPayments) {
            try {
                paymentService.syncInProgressPayment(payment);
            } catch (Exception e) {
                log.error("[OrderExpirationScheduler] IN_PROGRESS 주문 동기화 중 오류 발생: orderNo={}, error={}",
                        payment.getOrder() != null ? payment.getOrder().getOrderNo() : "UNKNOWN", e.getMessage());
            }
        }
    }

    public void retryPendingAutoCancels() {
        List<Payment> retryTargets = paymentRepository.findByFailReason("AUTO_CANCEL_RETRY_NEEDED");
        if (retryTargets.isEmpty()) {
            return;
        }

        log.info("[OrderExpirationScheduler] 미완료 자동 환불 재시도 대상 {}건 발견 -> 토스 취소 재호출 시작", retryTargets.size());
        for (Payment payment : retryTargets) {
            try {
                paymentService.retryPendingAutoCancel(payment);
            } catch (Exception e) {
                log.error("[OrderExpirationScheduler] 자동 환불 재호출 중 오류 발생: paymentKey={}, error={}",
                        payment.getPaymentKey(), e.getMessage());
            }
        }
    }
}

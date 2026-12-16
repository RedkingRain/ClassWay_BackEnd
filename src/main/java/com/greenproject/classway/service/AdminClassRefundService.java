package com.greenproject.classway.service;

import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
@RequiredArgsConstructor
public class AdminClassRefundService {
    private final OrderItemRepository orderItemRepository;
    private final OrderRepository orderRepository;
    private final EntityManager entityManager;
    private final PaymentService paymentService;
    private final AlarmService alarmService;

    // PAID 상태가 미완료 작업의 기록 역할을 한다. 토스 멱등키는 기존 환불 엔진이 보장한다.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refundFutureReservation(Integer orderItemId) {
        OrderItem initial = orderItemRepository.findById(orderItemId)
                .orElseThrow(() -> new InvalidStateException("환불할 주문 항목을 찾을 수 없습니다."));
        orderRepository.findByOrderNoWithLock(initial.getOrder().getOrderNo())
                .orElseThrow(() -> new InvalidStateException("환불할 주문을 찾을 수 없습니다."));
        entityManager.refresh(initial, LockModeType.PESSIMISTIC_WRITE);
        OrderItem item = initial;
        if (item.getStatus() != OrderItemStatus.PAID
                || item.getSchedule() == null || item.getSchedule().getStatus() != ScheduleStatus.CANCELED) {
            return;
        }
        String reason = item.getClazz().getStatus() == ClassStatus.STOPPED
                ? "클래스 판매 중지에 따른 전액 환불" : "강사 회차 취소에 따른 전액 환불";
        paymentService.refundCanceledSchedule(item, reason);
        alarmService.send(item.getOrder().getUser(), AlarmType.CLASS,
                item.getClassTitle() + " 클래스의 예약이 취소되어 전액 환불되었습니다.", "/my/orders");
    }
}

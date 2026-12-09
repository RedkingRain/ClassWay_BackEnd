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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TutorScheduleRefundService {
    private final OrderItemRepository orderItemRepository;
    private final OrderRepository orderRepository;
    private final EntityManager entityManager;
    private final PaymentService paymentService;
    private final AlarmService alarmService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refundCanceledSchedule(Integer orderItemId) {
        OrderItem item = orderItemRepository.findById(orderItemId)
                .orElseThrow(() -> new InvalidStateException("환불할 주문 항목을 찾을 수 없습니다."));
        orderRepository.findByOrderNoWithLock(item.getOrder().getOrderNo())
                .orElseThrow(() -> new InvalidStateException("환불할 주문을 찾을 수 없습니다."));
        entityManager.refresh(item, LockModeType.PESSIMISTIC_WRITE);
        if (item.getStatus() != OrderItemStatus.PAID || item.getClazz().getStatus() == ClassStatus.STOPPED
                || item.getSchedule() == null || item.getSchedule().getStatus() != ScheduleStatus.CANCELED) {
            return;
        }
        paymentService.refundOrderForTutorCanceledSchedule(item);
        alarmService.send(item.getOrder().getUser(), AlarmType.CLASS,
                item.getClassTitle() + " 클래스의 회차가 취소되어 전액 환불되었습니다.", "/my/orders");
    }
}

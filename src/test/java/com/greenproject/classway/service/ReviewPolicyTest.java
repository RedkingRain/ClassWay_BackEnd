package com.greenproject.classway.service;

import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.ScheduleStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewPolicyTest {
    @Test
    void onlineReviewOpensOnTenthCalendarDayAfterPayment() {
        Reservation reservation = reservation(ClassType.ONLINE);
        Payment payment = paidOn(2026, 12, 1);

        assertFalse(ReviewPolicy.canWrite(reservation, payment, false, LocalDate.of(2026, 12, 10)));
        assertTrue(ReviewPolicy.canWrite(reservation, payment, false, LocalDate.of(2026, 12, 11)));
        assertFalse(ReviewPolicy.canWrite(reservation, payment, true, LocalDate.of(2026, 12, 11)));
    }

    @Test
    void offlineReviewOpensDayAfterSessionButRefundAndCancellationBlockIt() {
        Reservation reservation = reservation(ClassType.OFFLINE);
        ClassSchedule schedule = new ClassSchedule();
        schedule.setStartAt(LocalDateTime.of(2026, 12, 1, 14, 0));
        schedule.setStatus(ScheduleStatus.OPEN);
        reservation.setSchedule(schedule);
        Payment payment = paidOn(2026, 11, 25);
        LocalDate nextDay = LocalDate.of(2026, 12, 2);

        assertFalse(ReviewPolicy.canWrite(reservation, payment, false, LocalDate.of(2026, 12, 1)));
        assertTrue(ReviewPolicy.canWrite(reservation, payment, false, nextDay));
        reservation.getOrderItem().setStatus(OrderItemStatus.REFUNDED);
        assertFalse(ReviewPolicy.canWrite(reservation, payment, false, nextDay));
        reservation.getOrderItem().setStatus(OrderItemStatus.PAID);
        schedule.setStatus(ScheduleStatus.CANCELED);
        assertFalse(ReviewPolicy.canWrite(reservation, payment, false, nextDay));
        schedule.setStatus(ScheduleStatus.OPEN);
        reservation.setStatus(ReservationStatus.CANCELED);
        assertFalse(ReviewPolicy.canWrite(reservation, payment, false, nextDay));
    }

    private Reservation reservation(ClassType type) {
        ClassEntity clazz = new ClassEntity();
        clazz.setClassType(type);
        OrderItem orderItem = new OrderItem();
        orderItem.setStatus(OrderItemStatus.PAID);
        Reservation reservation = new Reservation();
        reservation.setClazz(clazz);
        reservation.setOrderItem(orderItem);
        reservation.setStatus(ReservationStatus.RESERVED);
        return reservation;
    }

    private Payment paidOn(int year, int month, int day) {
        Payment payment = new Payment();
        payment.setStatus(PaymentStatus.DONE);
        payment.setApprovedAt(LocalDateTime.of(year, month, day, 15, 0));
        return payment;
    }
}

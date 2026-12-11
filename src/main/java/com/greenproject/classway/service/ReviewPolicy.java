package com.greenproject.classway.service;

import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.ScheduleStatus;

import java.time.LocalDate;

final class ReviewPolicy {
    private ReviewPolicy() {}

    static LocalDate availableDate(Reservation reservation, Payment payment) {
        if (reservation.getStatus() == ReservationStatus.CANCELED
                || reservation.getOrderItem().getStatus() != OrderItemStatus.PAID
                || payment == null || payment.getApprovedAt() == null
                || (payment.getStatus() != PaymentStatus.DONE
                    && payment.getStatus() != PaymentStatus.PARTIAL_CANCELED)
                || (reservation.getSchedule() != null
                    && reservation.getSchedule().getStatus() == ScheduleStatus.CANCELED)) {
            return null;
        }
        if (reservation.getClazz().getClassType() == ClassType.ONLINE) {
            return payment.getApprovedAt().toLocalDate().plusDays(10);
        }
        return reservation.getSchedule() != null
                ? reservation.getSchedule().getStartAt().toLocalDate().plusDays(1) : null;
    }

    static boolean canWrite(Reservation reservation, Payment payment, boolean hasReview, LocalDate today) {
        LocalDate availableDate = availableDate(reservation, payment);
        return !hasReview && availableDate != null && !today.isBefore(availableDate);
    }
}

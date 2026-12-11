package com.greenproject.classway.service;

import com.greenproject.classway.entity.Category;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Refund;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.TutorApprovalStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassQnaRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.InquiryRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OperationsStatisticsServiceTest {
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final OrderItemRepository orderItems = mock(OrderItemRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final RefundRepository refunds = mock(RefundRepository.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final TutorProfileService tutorProfiles = mock(TutorProfileService.class);
    private final TutorRepository tutors = mock(TutorRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final InquiryRepository inquiries = mock(InquiryRepository.class);
    private final OperationsStatisticsService service = new OperationsStatisticsService(reservations, orderItems, payments,
            refunds, users, tutors, inquiries,
            mock(ClassQnaRepository.class), mock(ClassScheduleRepository.class), classes, tutorProfiles);

    @Test
    void adminCountsRolesAndKeepsRefundsFromEarlierPayments() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        User active = new User();
        active.setStatus(UserState.ACTIVE);
        Tutor pending = new Tutor();
        pending.setUser(active);
        pending.setAppliedAt(now.minusDays(1));
        Tutor withdrawn = new Tutor();
        User inactive = new User();
        inactive.setStatus(UserState.WITHDRAWN);
        withdrawn.setUser(inactive);
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(7);
        OrderItem item = new OrderItem();
        item.setClazz(clazz);
        Refund refund = new Refund();
        refund.setOrderItem(item);
        refund.setRefundAmount(5000);
        refund.setProcessedAt(now);
        when(tutors.findByApprovalStatusOrderByAppliedAtAsc(TutorApprovalStatus.PENDING))
                .thenReturn(List.of(pending, withdrawn));
        when(users.countByStatusAndRole(UserState.ACTIVE, UserRole.STUDENT)).thenReturn(15L);
        when(users.countByStatusAndRole(UserState.ACTIVE, UserRole.TUTOR)).thenReturn(6L);
        when(inquiries.findFirstByStatusAndIsDeletedFalseOrderByCreatedAtAsc(any())).thenReturn(Optional.empty());
        when(refunds.findCompletedForStatistics(any(), any())).thenReturn(List.of(refund));
        when(orderItems.countCanceledScheduleRefundPending()).thenReturn(2L);
        when(payments.countByFailReasonAndStatus("AUTO_CANCEL_RETRY_NEEDED", PaymentStatus.DONE)).thenReturn(3L);

        var result = service.admin("WEEK", null);

        assertEquals(6, result.members().get(1).count());
        assertEquals(15, result.members().getFirst().count());
        assertEquals(1, result.members().get(2).count());
        assertEquals(-5000, result.metrics().get("revenue").value());
        assertEquals(5, result.actions().get(2).count());
    }

    @Test
    void completedRefundIsDeductedFromApprovedPaymentEvenWhenItemIsNowRefunded() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        Tutor tutor = new Tutor();
        tutor.setTutorId(3);
        Category category = new Category();
        category.setName("디자인");
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(7);
        clazz.setTitle("디자인 수업");
        clazz.setClassType(ClassType.ONLINE);
        clazz.setTutor(tutor);
        clazz.setCategory(category);
        OrderItem item = new OrderItem();
        item.setClazz(clazz);
        item.setQuantity(2);
        item.setFinalItemPrice(10000);
        item.setStatus(OrderItemStatus.REFUNDED);
        Reservation reservation = new Reservation();
        reservation.setClazz(clazz);
        reservation.setOrderItem(item);
        reservation.setReservedAt(now);
        Refund refund = new Refund();
        refund.setOrderItem(item);
        refund.setRefundAmount(2000);
        refund.setProcessedAt(now);
        when(tutorProfiles.approvedTutor()).thenReturn(tutor);
        when(reservations.findForStatistics(any(), any())).thenReturn(List.of(reservation));
        when(orderItems.findPaidForStatistics(any(), any())).thenReturn(List.<Object[]>of(new Object[]{item, now}));
        when(refunds.findCompletedForStatistics(any(), any())).thenReturn(List.of(refund));

        var result = service.tutor("WEEK", null);

        assertEquals(8000, result.metrics().get("revenue").value());
        assertEquals(1, result.metrics().get("reservations").value());
        assertEquals(2, result.metrics().get("learners").value());
        assertEquals(8000, result.classes().getFirst().revenue());
    }

    @Test
    void canceledReservationFailureDoesNotCountAsRevenue() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        Tutor tutor = new Tutor();
        tutor.setTutorId(3);
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(7);
        clazz.setTutor(tutor);
        OrderItem item = new OrderItem();
        item.setClazz(clazz);
        item.setStatus(OrderItemStatus.CANCELED);
        item.setFinalItemPrice(10000);
        when(tutorProfiles.approvedTutor()).thenReturn(tutor);
        when(orderItems.findPaidForStatistics(any(), any())).thenReturn(List.<Object[]>of(new Object[]{item, now}));

        var result = service.tutor("WEEK", null);

        assertEquals(0, result.metrics().get("revenue").value());
        assertEquals(0, result.classes().size());
    }

    @Test
    void tutorCannotFilterAnotherTutorsClass() {
        Tutor owner = new Tutor();
        owner.setTutorId(3);
        Tutor other = new Tutor();
        other.setTutorId(4);
        ClassEntity clazz = new ClassEntity();
        clazz.setTutor(other);
        when(tutorProfiles.approvedTutor()).thenReturn(owner);
        when(classes.findById(7)).thenReturn(Optional.of(clazz));

        assertThrows(InvalidStateException.class, () -> service.tutor("MONTH", 7));
    }
}

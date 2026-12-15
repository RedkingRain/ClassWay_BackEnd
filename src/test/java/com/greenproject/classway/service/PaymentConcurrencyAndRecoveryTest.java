package com.greenproject.classway.service;

import com.greenproject.classway.dto.PaymentDto.ConfirmRequest;
import com.greenproject.classway.dto.PaymentDto.ConfirmResponse;
import com.greenproject.classway.dto.PaymentDto.TossApproveResponse;
import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.repository.CartItemRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.scheduler.OrderExpirationScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentConcurrencyAndRecoveryTest {
    private final UserRepository users = mock(UserRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final OrderItemRepository orderItems = mock(OrderItemRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);

    private final PaymentService paymentService = new PaymentService(
            users, orders, orderItems, payments,
            mock(ClassEntityRepository.class), mock(ClassScheduleRepository.class),
            reservations, mock(CartItemRepository.class), mock(RefundRepository.class)
    );

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void confirmOrderReturnsProcessingWhenPaymentAlreadyInProgress() {
        String email = "student@classway.test";
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, List.of())
        );

        User user = new User();
        user.setEmail(email);

        Order order = new Order();
        order.setOrderNo("ORD-100");
        order.setUser(user);
        order.setFinalAmount(10000);
        order.setStatus(OrderStatus.PENDING);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.IN_PROGRESS);

        when(orders.findByOrderNoWithLock("ORD-100")).thenReturn(Optional.of(order));
        when(payments.findByOrder(order)).thenReturn(Optional.of(payment));

        ConfirmRequest request = new ConfirmRequest();
        request.setOrder_no("ORD-100");
        request.setPaymentKey("pk_123");
        request.setAmount(10000);

        ConfirmResponse response = paymentService.confirmOrder(request);

        assertEquals("PROCESSING", response.getStatus());
        verify(reservations, never()).saveAll(any());
    }

    @Test
    void completeReservationDoesNotResurrectCanceledOrder() {
        PaymentService spyService = org.mockito.Mockito.spy(paymentService);

        Order canceledOrder = new Order();
        canceledOrder.setOrderNo("ORD-200");
        canceledOrder.setFinalAmount(15000);
        canceledOrder.setStatus(OrderStatus.CANCELED);

        Payment payment = new Payment();
        payment.setOrder(canceledOrder);
        payment.setStatus(PaymentStatus.ABORTED);

        when(orderItems.findByOrder(canceledOrder)).thenReturn(List.of());
        when(orders.findByOrderNoWithLock("ORD-200")).thenReturn(Optional.of(canceledOrder));
        when(payments.findByOrder(canceledOrder)).thenReturn(Optional.of(payment));
        org.springframework.web.client.RestClient mockRestClient = mock(org.springframework.web.client.RestClient.class);
        when(mockRestClient.post()).thenThrow(new org.springframework.web.client.RestClientException("mock"));
        org.mockito.Mockito.doReturn(mockRestClient).when(spyService).createTimeoutRestClient();

        ConfirmResponse response = spyService.completeReservationInTx(
                canceledOrder, payment, "pk_200", new TossApproveResponse()
        );

        assertEquals("RESERVATION_FAILED", response.getStatus());
        assertEquals(OrderStatus.CANCELED, canceledOrder.getStatus());
        verify(reservations, never()).saveAll(any());
    }

    @Test
    void schedulerSyncUsesFetchJoinQueryToAvoidLazyInitializationException() {
        OrderExpirationScheduler scheduler = new OrderExpirationScheduler(
                orders, orderItems, payments, paymentService
        );
        when(payments.findByStatusWithOrder(PaymentStatus.IN_PROGRESS)).thenReturn(List.of());

        scheduler.syncPendingInProgressOrders();

        verify(payments).findByStatusWithOrder(PaymentStatus.IN_PROGRESS);
        verify(payments, never()).findByStatus(PaymentStatus.IN_PROGRESS);
    }
}

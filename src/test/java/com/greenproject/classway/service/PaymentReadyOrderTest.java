package com.greenproject.classway.service;

import com.greenproject.classway.dto.PaymentDto.ReadyRequest;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.CartItemRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PaymentReadyOrderTest {
    private final UserRepository users = mock(UserRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final PaymentService service = new PaymentService(users, orders,
            mock(OrderItemRepository.class), mock(PaymentRepository.class),
            mock(ClassEntityRepository.class), mock(ClassScheduleRepository.class),
            mock(ReservationRepository.class), mock(CartItemRepository.class),
            mock(RefundRepository.class));

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void withdrawnUserCannotCreatePendingOrderAfterEarlierAuthentication() {
        String email = "student@classway.test";
        User user = new User();
        user.setStatus(UserState.WITHDRAWN);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, List.of()));
        when(users.findByEmailForUpdate(email)).thenReturn(Optional.of(user));

        assertThrows(InvalidStateException.class, () -> service.readyOrder(new ReadyRequest()));

        verify(users).findByEmailForUpdate(email);
        verifyNoInteractions(orders);
    }
}

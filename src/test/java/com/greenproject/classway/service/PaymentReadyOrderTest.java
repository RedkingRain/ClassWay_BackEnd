package com.greenproject.classway.service;

import com.greenproject.classway.dto.PaymentDto.ItemRequest;
import com.greenproject.classway.dto.PaymentDto.ReadyRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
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

import java.time.LocalDateTime;
import java.time.ZoneId;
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
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final ClassScheduleRepository schedules = mock(ClassScheduleRepository.class);
    private final PaymentService service = new PaymentService(users, orders,
            mock(OrderItemRepository.class), mock(PaymentRepository.class),
            classes, schedules,
            mock(ReservationRepository.class), mock(CartItemRepository.class),
            mock(RefundRepository.class));

    @Test
    void openScheduleCannotBePurchasedAfterItsStartTime() {
        String email = "student@classway.test";
        User user = new User();
        user.setStatus(UserState.ACTIVE);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, List.of()));
        when(users.findByEmailForUpdate(email)).thenReturn(Optional.of(user));
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(7);
        clazz.setStatus(ClassStatus.PUBLISHED);
        clazz.setClassType(ClassType.OFFLINE);
        ClassSchedule schedule = new ClassSchedule();
        schedule.setClazz(clazz);
        schedule.setScheduleId(12);
        schedule.setCapacity(10);
        schedule.setStartAt(LocalDateTime.now(ZoneId.of("Asia/Seoul")).minusMinutes(10));
        when(classes.findById(7)).thenReturn(Optional.of(clazz));
        when(schedules.findById(12)).thenReturn(Optional.of(schedule));
        ReadyRequest request = new ReadyRequest();
        ItemRequest item = new ItemRequest();
        item.setClassId(7);
        item.setScheduleId(12);
        item.setQuantity(1);
        request.setItems(List.of(item));

        assertThrows(InvalidStateException.class, () -> service.readyOrder(request));
    }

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

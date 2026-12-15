package com.greenproject.classway.service;

import com.greenproject.classway.dto.EmailVerifyRequest;
import com.greenproject.classway.dto.PasswordResetRequest;
import com.greenproject.classway.dto.PaymentDto.RefundRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.EmailVerification;
import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.UnauthenticatedException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.AccessTokenBlacklistRepository;
import com.greenproject.classway.repository.CartItemRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.EmailVerificationRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefreshTokenRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.TutorsCareerFileRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.security.CookieCsrfOriginFilter;
import com.greenproject.classway.security.JwtTokenProvider;
import com.greenproject.classway.service.file.FileStorageService;
import com.greenproject.classway.service.file.FileValidator;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class P1P2SecurityHardeningTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void cookieCsrfOriginFilterAllowsValidOriginAndBlocksEvilOrigin() throws Exception {
        CookieCsrfOriginFilter filter = new CookieCsrfOriginFilter("http://localhost:5173,https://classway.kr");
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest allowedReq = new MockHttpServletRequest("POST", "/auth/refresh");
        allowedReq.addHeader("Origin", "http://localhost:5173");
        MockHttpServletResponse allowedRes = new MockHttpServletResponse();
        filter.doFilter(allowedReq, allowedRes, chain);
        assertEquals(200, allowedRes.getStatus());
        verify(chain).doFilter(allowedReq, allowedRes);

        MockHttpServletRequest evilReq = new MockHttpServletRequest("POST", "/auth/refresh");
        evilReq.addHeader("Origin", "https://evil.example");
        MockHttpServletResponse evilRes = new MockHttpServletResponse();
        filter.doFilter(evilReq, evilRes, chain);
        assertEquals(403, evilRes.getStatus());

        MockHttpServletRequest missingReq = new MockHttpServletRequest("POST", "/auth/social/login");
        MockHttpServletResponse missingRes = new MockHttpServletResponse();
        filter.doFilter(missingReq, missingRes, chain);
        assertEquals(403, missingRes.getStatus());
    }

    @Test
    void jwtTokenProviderReturnsFalseWhenTokenTypeMissing() {
        String secret = "0123456789abcdef0123456789abcdef";
        JwtTokenProvider provider = new JwtTokenProvider(secret);
        String tokenWithoutType = Jwts.builder()
                .setSubject("user@test.com")
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();

        assertFalse(provider.validateAccessToken(tokenWithoutType));
        assertFalse(provider.validateRefreshToken(tokenWithoutType));
    }

    @Test
    void authServiceEnforcesOtpCooldownAndMaxAttemptsAndPasswordPolicy() {
        EmailVerificationRepository verifications = mock(EmailVerificationRepository.class);
        AuthService authService = new AuthService(
                mock(UserRepository.class), mock(TutorRepository.class),
                mock(RefreshTokenRepository.class), mock(AccessTokenBlacklistRepository.class),
                mock(TutorsCareerFileRepository.class), mock(AuthenticationManager.class),
                mock(JwtTokenProvider.class), mock(PasswordEncoder.class),
                mock(FileStorageService.class), mock(FileValidator.class),
                verifications, mock(JavaMailSender.class)
        );

        EmailVerification recent = new EmailVerification();
        recent.setCreatedAt(LocalDateTime.now().minusSeconds(10));
        when(verifications.findTopByEmailOrderByIdDesc("a@b.com")).thenReturn(Optional.of(recent));
        assertThrows(InvalidStateException.class, () -> authService.sendVerificationEmail("a@b.com"));

        EmailVerification fiveAttempt = new EmailVerification();
        fiveAttempt.setCode("123456");
        fiveAttempt.setAttemptCount(4);
        fiveAttempt.setExpiresAt(LocalDateTime.now().plusMinutes(3));
        when(verifications.findTopByEmailOrderByIdDesc("b@b.com")).thenReturn(Optional.of(fiveAttempt));
        assertThrows(UnauthenticatedException.class,
                () -> authService.verifyEmailCode(new EmailVerifyRequest("b@b.com", "000000")));
        verify(verifications).delete(fiveAttempt);

        PasswordResetRequest weakReset = new PasswordResetRequest("b@b.com", "123456", "weak1!");
        assertThrows(InvalidStateException.class, () -> authService.resetPassword(weakReset));
    }

    @Test
    void demotedTutorIsRejectedInTutorProfileService() {
        UserRepository users = mock(UserRepository.class);
        TutorProfileService service = new TutorProfileService(
                mock(TutorRepository.class), users, mock(UserService.class)
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("demoted@test.com", null, List.of())
        );

        User demoted = new User();
        demoted.setEmail("demoted@test.com");
        demoted.setRole(UserRole.STUDENT);
        demoted.setStatus(UserState.ACTIVE);
        when(users.findByEmail("demoted@test.com")).thenReturn(Optional.of(demoted));

        assertThrows(AuthorizationFailureException.class, service::approvedTutor);
    }

    @Test
    void refundOrderClaimsRefundInProgressInTx1AndRollsBackToPaidWhenTossFails() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        OrderItemRepository orderItemRepo = mock(OrderItemRepository.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        ReservationRepository reservationRepo = mock(ReservationRepository.class);

        PaymentService paymentService = spy(new PaymentService(
                mock(UserRepository.class), orderRepo, orderItemRepo, paymentRepo,
                mock(ClassEntityRepository.class), mock(ClassScheduleRepository.class),
                reservationRepo, mock(CartItemRepository.class), mock(RefundRepository.class)
        ));

        String email = "student@classway.test";
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, List.of())
        );

        User user = new User();
        user.setEmail(email);

        Order order = new Order();
        order.setOrderNo("ORD-REFUND-1");
        order.setUser(user);
        order.setFinalAmount(10000);
        order.setStatus(OrderStatus.PAID);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setPaymentKey("pk_refund_1");
        payment.setAmount(10000);
        payment.setStatus(PaymentStatus.DONE);
        payment.setApprovedAt(LocalDateTime.now().minusDays(1));

        ClassEntity clazz = new ClassEntity();
        clazz.setClassType(ClassType.ONLINE);

        OrderItem item = new OrderItem();
        item.setOrderItemId(10);
        item.setOrder(order);
        item.setClazz(clazz);
        item.setClassTitle("온라인 테스트 강의");
        item.setFinalItemPrice(10000);
        item.setStatus(OrderItemStatus.PAID);

        Reservation reservation = new Reservation();
        reservation.setReservationId(20);
        reservation.setOrderItem(item);
        reservation.setFirstWatchedAt(null);

        when(orderRepo.findByOrderNoWithLock("ORD-REFUND-1")).thenReturn(Optional.of(order));
        when(paymentRepo.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orderItemRepo.findByOrder(order)).thenReturn(List.of(item));
        when(reservationRepo.findByOrderItem(item)).thenReturn(Optional.of(reservation));
        when(reservationRepo.findByIdWithLock(20)).thenReturn(Optional.of(reservation));

        List<OrderStatus> statusTransitions = new ArrayList<>();
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> {
            Order saved = inv.getArgument(0);
            statusTransitions.add(saved.getStatus());
            return saved;
        });

        org.springframework.web.client.RestClient mockRestClient = mock(org.springframework.web.client.RestClient.class);
        when(mockRestClient.post()).thenThrow(new org.springframework.web.client.RestClientException("toss error"));
        doReturn(mockRestClient).when(paymentService).createTimeoutRestClient();

        assertThrows(RuntimeException.class,
                () -> paymentService.refundOrder(new RefundRequest("ORD-REFUND-1", "단순 변심")));

        assertEquals(List.of(OrderStatus.REFUND_IN_PROGRESS, OrderStatus.PAID), statusTransitions);
        assertEquals(OrderStatus.PAID, order.getStatus());
        assertEquals(PaymentStatus.DONE, payment.getStatus());
    }
}

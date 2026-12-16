package com.greenproject.classway.service;

import com.greenproject.classway.dto.PaymentDto.ConfirmRequest;
import com.greenproject.classway.dto.PaymentDto.TossCancelResponse;
import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentAutoCancelTest {
    @Mock OrderRepository orders;
    @Mock PaymentRepository payments;
    @Spy @InjectMocks PaymentService service;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void reportsPendingUntilPaymentCancellationIsConfirmed() {
        User user = new User();
        user.setEmail("student@classway.test");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getEmail(), null));
        Order order = new Order();
        order.setUser(user);
        order.setOrderNo("order-1");
        order.setFinalAmount(10000);
        order.setStatus(OrderStatus.CANCELED);
        Payment payment = new Payment();
        payment.setPaymentKey("key-1");
        payment.setStatus(PaymentStatus.DONE);
        payment.setFailReason("AUTO_CANCEL_RETRY_NEEDED");
        when(orders.findByOrderNo(order.getOrderNo())).thenReturn(Optional.of(order));
        when(orders.findByOrderNoWithLock(order.getOrderNo())).thenReturn(Optional.of(order));
        when(payments.findByOrder(order)).thenReturn(Optional.of(payment));

        TossCancelResponse canceled = new TossCancelResponse();
        canceled.setStatus("CANCELED");
        doThrow(new IllegalStateException("timeout")).doReturn(canceled)
                .when(service).cancelTossPayment(anyString(), anyString(), isNull());

        var pending = service.checkOrderStatus(order.getOrderNo());
        assertThat(pending.getCancelStatus()).isEqualTo("취소 진행 중");
        assertThat(pending.getMessage()).contains("취소를 처리 중").doesNotContain("취소되었습니다", "정원 초과");

        var request = new ConfirmRequest(payment.getPaymentKey(), order.getOrderNo(), order.getFinalAmount());
        var completed = service.confirmOrder(request);
        assertThat(completed.getCancelStatus()).isEqualTo("취소 완료");
        assertThat(completed.getMessage()).contains("취소되었습니다").doesNotContain("처리 중");
        assertThat(service.checkOrderStatus(order.getOrderNo()).getMessage()).isEqualTo(completed.getMessage());
    }
}

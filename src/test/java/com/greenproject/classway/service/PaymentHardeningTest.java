package com.greenproject.classway.service;

import com.greenproject.classway.dto.PaymentDto.ConfirmRequest;
import com.greenproject.classway.dto.PaymentDto.ConfirmResponse;
import com.greenproject.classway.dto.PaymentDto.ItemRequest;
import com.greenproject.classway.dto.PaymentDto.ReadyRequest;
import com.greenproject.classway.dto.PaymentDto.TossApproveResponse;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.ReservationStatus;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentHardeningTest {
    private static final String EMAIL = "student@classway.test";

    private final UserRepository users = mock(UserRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final OrderItemRepository orderItems = mock(OrderItemRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final ClassScheduleRepository schedules = mock(ClassScheduleRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final CartItemRepository cartItems = mock(CartItemRepository.class);
    private final RefundRepository refunds = mock(RefundRepository.class);

    private final PaymentService paymentService = new PaymentService(
            users, orders, orderItems, payments, classes, schedules, reservations, cartItems, refunds
    );

    private User user;
    private ClassEntity onlineClass;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(paymentService, "tossSecretKey", "test_sk_dummy");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(EMAIL, null, List.of())
        );

        user = new User();
        user.setId(1);
        user.setEmail(EMAIL);
        user.setName("학생");

        onlineClass = new ClassEntity();
        onlineClass.setClassId(10);
        onlineClass.setTitle("온라인 보안 강의");
        onlineClass.setClassType(ClassType.ONLINE);
        onlineClass.setStatus(ClassStatus.PUBLISHED);
        onlineClass.setPrice(50000);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readyOrderRejectsOnlineClassWithQuantityOverOne() {
        when(users.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));
        when(orders.findByUserAndStatus(user, OrderStatus.PENDING)).thenReturn(List.of());
        when(classes.findById(10)).thenReturn(Optional.of(onlineClass));

        ItemRequest item = new ItemRequest();
        item.setClassId(10);
        item.setQuantity(2);

        ReadyRequest request = new ReadyRequest();
        request.setItems(List.of(item));

        assertThrows(InvalidStateException.class, () -> paymentService.readyOrder(request));
        verify(orders, never()).save(any());
    }

    @Test
    void readyOrderRejectsDuplicateOnlineClassInSameOrder() {
        when(users.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));
        when(orders.findByUserAndStatus(user, OrderStatus.PENDING)).thenReturn(List.of());
        when(classes.findById(10)).thenReturn(Optional.of(onlineClass));
        when(reservations.existsByUser_EmailAndClazz_ClassIdAndStatus(EMAIL, 10, ReservationStatus.RESERVED))
                .thenReturn(false);

        ItemRequest item1 = new ItemRequest();
        item1.setClassId(10);
        item1.setQuantity(1);

        ItemRequest item2 = new ItemRequest();
        item2.setClassId(10);
        item2.setQuantity(1);

        ReadyRequest request = new ReadyRequest();
        request.setItems(List.of(item1, item2));

        assertThrows(InvalidStateException.class, () -> paymentService.readyOrder(request));
        verify(orders, never()).save(any());
    }

    @Test
    void readyOrderRejectsAlreadyReservedOnlineClass() {
        when(users.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));
        when(orders.findByUserAndStatus(user, OrderStatus.PENDING)).thenReturn(List.of());
        when(classes.findById(10)).thenReturn(Optional.of(onlineClass));
        when(reservations.existsByUser_EmailAndClazz_ClassIdAndStatus(EMAIL, 10, ReservationStatus.RESERVED))
                .thenReturn(true);

        ItemRequest item = new ItemRequest();
        item.setClassId(10);
        item.setQuantity(1);

        ReadyRequest request = new ReadyRequest();
        request.setItems(List.of(item));

        assertThrows(ResourceConflictException.class, () -> paymentService.readyOrder(request));
        verify(orders, never()).save(any());
    }

    @Test
    void confirmOrderReturnsProcessingWhenCompleteReservationThrowsRuntimeException() {
        PaymentService spyService = spy(paymentService);

        Order order = new Order();
        order.setOrderNo("ORD-301");
        order.setUser(user);
        order.setFinalAmount(50000);
        order.setStatus(OrderStatus.PENDING);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.READY);

        when(orders.findByOrderNoWithLock("ORD-301")).thenReturn(Optional.of(order));
        when(orders.findByOrderNo("ORD-301")).thenReturn(Optional.of(order));
        when(payments.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orders.isOrderExpiredByDbTime("ORD-301")).thenReturn(false);

        RestClient mockRestClient = mock(RestClient.class);
        RestClient.RequestBodyUriSpec uriSpec = mock(RestClient.RequestBodyUriSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
        TossApproveResponse tossResp = new TossApproveResponse();
        tossResp.setStatus("DONE");

        when(mockRestClient.post()).thenReturn(uriSpec);
        when(uriSpec.uri(anyString())).thenReturn(uriSpec);
        when(uriSpec.header(anyString(), anyString())).thenReturn(uriSpec);
        when(uriSpec.contentType(any())).thenReturn(uriSpec);
        when(uriSpec.body(any(Object.class))).thenReturn(uriSpec);
        when(uriSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.body(TossApproveResponse.class)).thenReturn(tossResp);

        doReturn(mockRestClient).when(spyService).createTimeoutRestClient();
        doThrow(new RuntimeException("DB commit failure"))
                .when(spyService).completeReservationInTx(any(), any(), anyString(), any());

        ConfirmRequest request = new ConfirmRequest();
        request.setOrder_no("ORD-301");
        request.setPaymentKey("pk_301");
        request.setAmount(50000);

        ConfirmResponse response = spyService.confirmOrder(request);

        assertEquals("PROCESSING", response.getStatus());
        assertEquals(PaymentStatus.IN_PROGRESS, payment.getStatus());
        assertEquals("pk_301", payment.getPaymentKey());
    }

    @Test
    void confirmOrderRecoversWhenTossReturnsAlreadyProcessedPayment() {
        PaymentService spyService = spy(paymentService);

        Order order = new Order();
        order.setOrderNo("ORD-302");
        order.setUser(user);
        order.setFinalAmount(50000);
        order.setStatus(OrderStatus.PENDING);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.READY);

        when(orders.findByOrderNoWithLock("ORD-302")).thenReturn(Optional.of(order));
        when(orders.findByOrderNo("ORD-302")).thenReturn(Optional.of(order));
        when(payments.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orders.isOrderExpiredByDbTime("ORD-302")).thenReturn(false);

        RestClient mockRestClient = mock(RestClient.class);
        RestClient.RequestBodyUriSpec postSpec = mock(RestClient.RequestBodyUriSpec.class);
        HttpClientErrorException alreadyProcessedEx = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST,
                "Bad Request",
                HttpHeaders.EMPTY,
                "{\"code\":\"ALREADY_PROCESSED_PAYMENT\",\"message\":\"이미 처리된 결제입니다.\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8
        );
        when(mockRestClient.post()).thenReturn(postSpec);
        when(postSpec.uri(anyString())).thenReturn(postSpec);
        when(postSpec.header(anyString(), anyString())).thenReturn(postSpec);
        when(postSpec.contentType(any())).thenReturn(postSpec);
        when(postSpec.body(any(Object.class))).thenReturn(postSpec);
        when(postSpec.retrieve()).thenThrow(alreadyProcessedEx);

        TossApproveResponse singleDone = new TossApproveResponse();
        singleDone.setStatus("DONE");
        singleDone.setPaymentKey("pk_302");

        ConfirmResponse expected = ConfirmResponse.builder()
                .orderNo("ORD-302")
                .status("COMPLETED")
                .amount(50000)
                .build();

        doReturn(mockRestClient).when(spyService).createTimeoutRestClient();
        doReturn(singleDone).when(spyService).fetchTossPaymentSingle("ORD-302");
        doReturn(expected).when(spyService).completeReservationInTx(order, payment, "pk_302", singleDone);

        ConfirmRequest request = new ConfirmRequest();
        request.setOrder_no("ORD-302");
        request.setPaymentKey("pk_302");
        request.setAmount(50000);

        ConfirmResponse response = spyService.confirmOrder(request);

        assertEquals("COMPLETED", response.getStatus());
        verify(spyService).completeReservationInTx(order, payment, "pk_302", singleDone);
    }

    @Test
    void completeReservationInTxAutoCancelsDuplicateOnlineEnrollment() {
        PaymentService spyService = spy(paymentService);

        Order order = new Order();
        order.setOrderNo("ORD-303");
        order.setUser(user);
        order.setFinalAmount(50000);
        order.setStatus(OrderStatus.PENDING);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setClazz(onlineClass);
        item.setQuantity(1);
        item.setFinalItemPrice(50000);
        item.setStatus(OrderItemStatus.PENDING);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.IN_PROGRESS);

        when(orderItems.findByOrder(order)).thenReturn(List.of(item));
        when(classes.findStatusForUpdate(10)).thenReturn(Optional.of(ClassStatus.PUBLISHED.name()));
        when(users.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));
        when(orders.findByOrderNoWithLock("ORD-303")).thenReturn(Optional.of(order));
        when(payments.findByOrder(order)).thenReturn(Optional.of(payment));
        when(reservations.existsByUser_EmailAndClazz_ClassIdAndStatus(EMAIL, 10, ReservationStatus.RESERVED))
                .thenReturn(true);

        RestClient mockRestClient = mock(RestClient.class);
        when(mockRestClient.post()).thenThrow(new RestClientException("mock cancel"));
        doReturn(mockRestClient).when(spyService).createTimeoutRestClient();

        ConfirmResponse response = spyService.completeReservationInTx(
                order, payment, "pk_303", new TossApproveResponse()
        );

        assertEquals("RESERVATION_FAILED", response.getStatus());
        assertEquals(OrderStatus.CANCELED, order.getStatus());
        verify(users).findByEmailForUpdate(EMAIL);
        verify(reservations, never()).saveAll(any());
    }

    @Test
    void completeReservationInTxSucceedsForValidOnlineOrder() {
        PaymentService spyService = spy(paymentService);

        Order order = new Order();
        order.setOrderNo("ORD-304");
        order.setUser(user);
        order.setFinalAmount(50000);
        order.setStatus(OrderStatus.PENDING);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setClazz(onlineClass);
        item.setQuantity(1);
        item.setFinalItemPrice(50000);
        item.setStatus(OrderItemStatus.PENDING);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.IN_PROGRESS);

        TossApproveResponse tossDone = new TossApproveResponse();
        tossDone.setPaymentKey("pk_304");
        tossDone.setMethod("카드");

        when(orderItems.findByOrder(order)).thenReturn(List.of(item));
        when(classes.findStatusForUpdate(10)).thenReturn(Optional.of(ClassStatus.PUBLISHED.name()));
        when(users.findByEmailForUpdate(EMAIL)).thenReturn(Optional.of(user));
        when(orders.findByOrderNoWithLock("ORD-304")).thenReturn(Optional.of(order));
        when(payments.findByOrder(order)).thenReturn(Optional.of(payment));
        when(reservations.existsByUser_EmailAndClazz_ClassIdAndStatus(EMAIL, 10, ReservationStatus.RESERVED))
                .thenReturn(false);

        ConfirmResponse response = spyService.completeReservationInTx(order, payment, "pk_304", tossDone);

        assertEquals("COMPLETED", response.getStatus());
        assertEquals(OrderStatus.PAID, order.getStatus());
        assertEquals(PaymentStatus.DONE, payment.getStatus());
        verify(reservations).saveAll(any());
    }
}

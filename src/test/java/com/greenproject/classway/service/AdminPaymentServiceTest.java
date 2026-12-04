package com.greenproject.classway.service;

import com.greenproject.classway.dto.AdminPaymentDetailResponse;
import com.greenproject.classway.dto.AdminPaymentPageResponse;
import com.greenproject.classway.dto.PaymentDto.TossApproveResponse;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.Refund;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.RefundStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminPaymentServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final OrderItemRepository orderItemRepository = mock(OrderItemRepository.class);
    private final PaymentRepository paymentRepository = mock(PaymentRepository.class);
    private final RefundRepository refundRepository = mock(RefundRepository.class);
    private final PaymentService paymentService = mock(PaymentService.class);

    private final AdminPaymentService service = new AdminPaymentService(
            userRepository,
            orderRepository,
            orderItemRepository,
            paymentRepository,
            refundRepository,
            paymentService
    );

    @BeforeEach
    void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@classway.test", null, List.of())
        );
        User admin = new User();
        admin.setId(1);
        admin.setEmail("admin@classway.test");
        admin.setName("관리자");
        admin.setRole(UserRole.ADMIN);
        when(userRepository.findByEmail("admin@classway.test")).thenReturn(Optional.of(admin));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 관리자가_아니면_목록_및_상세_조회시_403_예외가_발생한다() {
        User student = new User();
        student.setId(2);
        student.setEmail("student@classway.test");
        student.setRole(UserRole.STUDENT);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("student@classway.test", null, List.of())
        );
        when(userRepository.findByEmail("student@classway.test")).thenReturn(Optional.of(student));

        assertThrows(AuthorizationFailureException.class,
                () -> service.getAdminPayments("ALL", null, 0, 10));
        assertThrows(AuthorizationFailureException.class,
                () -> service.getAdminPaymentDetail("CW-20261026-000118"));
    }

    @Test
    void 목록_조회시_대표클래스명_클래스수_최근환불일_상태를_정상_매핑한다() {
        User buyer = user(10, "최지우");
        Order order1 = order(100, "CW-20261026-000118", buyer, 168000, 3000, 7000, 158000, OrderStatus.PARTIAL_REFUNDED);
        Order order2 = order(101, "CW-20261025-000101", buyer, 79000, 0, 0, 79000, OrderStatus.PENDING);

        Page<Order> orderPage = new PageImpl<>(List.of(order1, order2), PageRequest.of(0, 10), 2);
        when(orderRepository.findAdminOrders(isNull(), eq("CW-2026"), any(Pageable.class)))
                .thenReturn(orderPage);

        OrderItem item1 = orderItem(1, order1, "홈베이킹 쿠키 클래스", ClassType.OFFLINE, null, 45000, OrderItemStatus.REFUNDED);
        OrderItem item2 = orderItem(2, order1, "마카롱 만들기", ClassType.OFFLINE, null, 63000, OrderItemStatus.PAID);
        OrderItem item3 = orderItem(3, order2, "아이패드 드로잉", ClassType.ONLINE, null, 79000, OrderItemStatus.PENDING);

        when(orderItemRepository.findByOrderInOrderByOrderItemIdAsc(List.of(order1, order2)))
                .thenReturn(List.of(item1, item2, item3));

        LocalDateTime latestRefundTime = LocalDateTime.of(2026, 10, 27, 10, 15);
        LocalDateTime olderRefundTime = LocalDateTime.of(2026, 10, 26, 9, 0);
        Refund r1 = refund(501, item1, 100, 45000, "일정 변경", latestRefundTime);
        Refund r2 = refund(500, item1, 100, 45000, "이전 이력", olderRefundTime);

        when(refundRepository.findByOrderItemInAndStatusOrderByProcessedAtDesc(
                List.of(item1, item2, item3), RefundStatus.COMPLETED))
                .thenReturn(List.of(r1, r2));

        AdminPaymentPageResponse result = service.getAdminPayments("ALL", "  CW-2026  ", -1, 100);

        assertEquals(2, result.getTotalCount());
        assertEquals(0, result.getPage());
        assertEquals(10, result.getSize());
        assertEquals(2, result.getItems().size());

        var first = result.getItems().get(0);
        assertEquals("CW-20261026-000118", first.getOrderNo());
        assertEquals("최지우", first.getBuyerName());
        assertEquals("홈베이킹 쿠키 클래스", first.getRepresentativeClassName());
        assertEquals(2, first.getTotalClassCount());
        assertEquals(158000, first.getPaidAmount());
        assertEquals(latestRefundTime, first.getLatestRefundedAt());
        assertEquals("PARTIAL_REFUNDED", first.getStatus());

        var second = result.getItems().get(1);
        assertEquals("PENDING", second.getStatus());
        assertNull(second.getLatestRefundedAt());
    }

    @Test
    void 목록_조회시_유효하지_않은_상태값이면_400_예외가_발생한다() {
        assertThrows(InvalidStateException.class,
                () -> service.getAdminPayments("INVALID_STATUS", null, 0, 10));
    }

    @Test
    void 목록_조회_결과가_없으면_하위_일괄_조회를_수행하지_않는다() {
        when(orderRepository.findAdminOrders(eq(OrderStatus.FAILED), isNull(), any(Pageable.class)))
                .thenReturn(Page.empty(PageRequest.of(0, 10)));

        AdminPaymentPageResponse result = service.getAdminPayments("FAILED", null, 0, 10);

        assertEquals(0, result.getTotalCount());
        assertTrue(result.getItems().isEmpty());
        verify(orderItemRepository, never()).findByOrderInOrderByOrderItemIdAsc(any());
    }

    @Test
    void 상세_조회시_존재하지_않는_주문번호면_404_예외가_발생한다() {
        when(orderRepository.findByOrderNoWithUser("NO-SUCH-ORDER")).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> service.getAdminPaymentDetail("NO-SUCH-ORDER"));
    }

    @Test
    void 상세_조회시_할인합산_누적환불_잔여금액_토스결제수단_온오프라인_정책문구를_정확히_반환한다() {
        User buyer = user(10, "최지우");
        Order order = order(100, "CW-20261026-000118", buyer, 168000, 3000, 7000, 158000, OrderStatus.PARTIAL_REFUNDED);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setMethod("카드");
        payment.setStatus(PaymentStatus.PARTIAL_CANCELED);
        payment.setApprovedAt(LocalDateTime.of(2026, 10, 24, 11, 20));

        LocalDateTime scheduleAt = LocalDateTime.of(2026, 11, 2, 14, 0);
        OrderItem offlineItem1 = orderItem(101, order, "홈베이킹 쿠키 클래스", ClassType.OFFLINE, scheduleAt, 45000, OrderItemStatus.REFUNDED);
        OrderItem offlineItem2 = orderItem(102, order, "원데이 마카롱 만들기", ClassType.OFFLINE, scheduleAt.plusDays(5), 63000, OrderItemStatus.REFUNDED);
        OrderItem onlineItem = orderItem(103, order, "아이패드 드로잉 온라인", ClassType.ONLINE, scheduleAt, 50000, OrderItemStatus.PAID);

        Refund refund1 = refund(501, offlineItem1, 100, 45000, "일정이 맞지 않아요", LocalDateTime.of(2026, 10, 27, 10, 15));
        Refund refund2 = refund(502, offlineItem2, 50, 31500, "개인 사정", LocalDateTime.of(2026, 10, 28, 9, 0));

        TossApproveResponse toss = new TossApproveResponse();
        when(orderRepository.findByOrderNoWithUser("CW-20261026-000118")).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orderItemRepository.findByOrderWithClassAndSchedule(order))
                .thenReturn(List.of(offlineItem1, offlineItem2, onlineItem));
        when(refundRepository.findCompletedRefundsListByOrder(order, RefundStatus.COMPLETED))
                .thenReturn(List.of(refund2, refund1));
        when(paymentService.fetchTossPaymentSingle("CW-20261026-000118")).thenReturn(toss);
        when(paymentService.formatPaymentMethod(toss)).thenReturn("신용카드 (신한 1234****5678)");

        AdminPaymentDetailResponse detail = service.getAdminPaymentDetail("CW-20261026-000118");

        var summary = detail.getOrderSummary();
        assertEquals("PARTIAL_REFUNDED", summary.getStatus());
        assertEquals("신용카드 (신한 1234****5678)", summary.getPaymentMethod());
        assertEquals(168000, summary.getTotalOrderAmount());
        assertEquals(10000, summary.getDiscountAmount());
        assertEquals(158000, summary.getPaidAmount());
        assertEquals(76500, summary.getTotalRefundedAmount());
        assertEquals(81500, summary.getRemainingAmount());

        // 오프라인은 scheduleAt 유지, 온라인은 schedule가 있어도 반드시 null
        assertEquals(scheduleAt, detail.getOrderItems().get(0).getScheduleAt());
        assertNull(detail.getOrderItems().get(2).getScheduleAt());
        assertEquals("ONLINE", detail.getOrderItems().get(2).getClassType());

        assertEquals(2, detail.getRefundHistories().size());
        assertEquals("수업 1~2일 전 50% 환불", detail.getRefundHistories().get(0).getAppliedPolicyText());
        assertEquals("수업 3일 전까지 전액 환불", detail.getRefundHistories().get(1).getAppliedPolicyText());
    }

    @Test
    void 상세_조회시_토스_API_실패하면_DB_결제수단으로_폴백한다() {
        User buyer = user(10, "이도윤");
        Order order = order(102, "CW-20261025-000101", buyer, 79000, 0, 0, 79000, OrderStatus.PAID);
        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setMethod("간편결제");
        payment.setStatus(PaymentStatus.DONE);
        payment.setApprovedAt(LocalDateTime.of(2026, 10, 25, 12, 0));

        OrderItem onlineItem = orderItem(201, order, "아이패드 드로잉", ClassType.ONLINE, null, 79000, OrderItemStatus.REFUNDED);
        Refund onlineRefund = refund(601, onlineItem, 100, 79000, "단순 변심", LocalDateTime.of(2026, 10, 26, 12, 0));

        when(orderRepository.findByOrderNoWithUser("CW-20261025-000101")).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orderItemRepository.findByOrderWithClassAndSchedule(order)).thenReturn(List.of(onlineItem));
        when(refundRepository.findCompletedRefundsListByOrder(order, RefundStatus.COMPLETED))
                .thenReturn(List.of(onlineRefund));
        when(paymentService.fetchTossPaymentSingle("CW-20261025-000101"))
                .thenThrow(new RuntimeException("Toss timeout"));

        AdminPaymentDetailResponse detail = service.getAdminPaymentDetail("CW-20261025-000101");

        assertEquals("간편결제", detail.getOrderSummary().getPaymentMethod());
        assertEquals("결제 후 10일 이내 · 미수강 전액 환불",
                detail.getRefundHistories().get(0).getAppliedPolicyText());
    }

    @Test
    void 상세_조회시_미결제_만료_주문은_토스_조회없이_승인일시_null_및_빈_환불목록을_반환한다() {
        User buyer = user(10, "김클래스");
        Order order = order(103, "CW-20261028-000123", buyer, 50000, 0, 0, 50000, OrderStatus.EXPIRED);
        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setMethod(null);
        payment.setStatus(PaymentStatus.READY);
        payment.setApprovedAt(null);

        when(orderRepository.findByOrderNoWithUser("CW-20261028-000123")).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orderItemRepository.findByOrderWithClassAndSchedule(order)).thenReturn(List.of());
        when(refundRepository.findCompletedRefundsListByOrder(order, RefundStatus.COMPLETED))
                .thenReturn(List.of());

        AdminPaymentDetailResponse detail = service.getAdminPaymentDetail("CW-20261028-000123");

        assertNotNull(detail.getOrderSummary());
        assertEquals("EXPIRED", detail.getOrderSummary().getStatus());
        assertNull(detail.getOrderSummary().getPaymentMethod());
        assertNull(detail.getOrderSummary().getPaidAt());
        assertNull(detail.getOrderSummary().getFailReason());
        assertTrue(detail.getRefundHistories().isEmpty());
        verify(paymentService, never()).fetchTossPaymentSingle(any());
    }

    @Test
    void 상세_조회시_결제_실패_주문이면_failReason을_반환한다() {
        User buyer = user(10, "박서준");
        Order order = order(104, "CW-20261018-000072", buyer, 62000, 0, 0, 62000, OrderStatus.FAILED);
        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setMethod("카드");
        payment.setStatus(PaymentStatus.ABORTED);
        payment.setFailReason("잔액이 부족합니다.");

        when(orderRepository.findByOrderNoWithUser("CW-20261018-000072")).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrder(order)).thenReturn(Optional.of(payment));
        when(orderItemRepository.findByOrderWithClassAndSchedule(order)).thenReturn(List.of());
        when(refundRepository.findCompletedRefundsListByOrder(order, RefundStatus.COMPLETED))
                .thenReturn(List.of());

        AdminPaymentDetailResponse detail = service.getAdminPaymentDetail("CW-20261018-000072");

        assertEquals("FAILED", detail.getOrderSummary().getStatus());
        assertEquals("잔액이 부족합니다.", detail.getOrderSummary().getFailReason());
        assertNull(detail.getOrderSummary().getPaidAt());
        verify(paymentService, never()).fetchTossPaymentSingle(any());
    }

    private User user(Integer id, String name) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        user.setRole(UserRole.STUDENT);
        return user;
    }

    private Order order(Integer id, String orderNo, User buyer, int total, int coupon, int point, int finalAmount, OrderStatus status) {
        Order order = new Order();
        order.setOrderId(id);
        order.setOrderNo(orderNo);
        order.setUser(buyer);
        order.setTotalAmount(total);
        order.setCouponDiscount(coupon);
        order.setPointUsed(point);
        order.setFinalAmount(finalAmount);
        order.setStatus(status);
        order.setOrderedAt(LocalDateTime.of(2026, 10, 24, 11, 20));
        return order;
    }

    private OrderItem orderItem(Integer id, Order order, String title, ClassType classType,
                                LocalDateTime startAt, int finalItemPrice, OrderItemStatus status) {
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(id);
        clazz.setTitle(title);
        clazz.setClassType(classType);

        ClassSchedule schedule = null;
        if (startAt != null) {
            schedule = new ClassSchedule();
            schedule.setScheduleId(id);
            schedule.setStartAt(startAt);
        }

        OrderItem item = new OrderItem();
        item.setOrderItemId(id);
        item.setOrder(order);
        item.setClazz(clazz);
        item.setSchedule(schedule);
        item.setClassTitle(title);
        item.setFinalItemPrice(finalItemPrice);
        item.setStatus(status);
        return item;
    }

    private Refund refund(Integer id, OrderItem item, int rate, int amount, String reason, LocalDateTime processedAt) {
        Refund refund = new Refund();
        refund.setRefundId(id);
        refund.setOrderItem(item);
        refund.setRefundRate(rate);
        refund.setRefundAmount(amount);
        refund.setReason(reason);
        refund.setStatus(RefundStatus.COMPLETED);
        refund.setProcessedAt(processedAt);
        return refund;
    }
}

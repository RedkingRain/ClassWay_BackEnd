package com.greenproject.classway.service;

import com.greenproject.classway.dto.AdminPaymentDetailResponse;
import com.greenproject.classway.dto.AdminPaymentDetailResponse.OrderItemInfo;
import com.greenproject.classway.dto.AdminPaymentDetailResponse.OrderSummary;
import com.greenproject.classway.dto.AdminPaymentDetailResponse.RefundHistoryInfo;
import com.greenproject.classway.dto.AdminPaymentListItemResponse;
import com.greenproject.classway.dto.AdminPaymentPageResponse;
import com.greenproject.classway.dto.PaymentDto.TossApproveResponse;
import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.Refund;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.RefundStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminPaymentService {

    private static final int MAX_PAGE_SIZE = 50;

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final PaymentService paymentService;

    /**
     * [GET /admin/payments] 관리자 결제·환불 목록 조회
     */
    @Transactional(readOnly = true)
    public AdminPaymentPageResponse getAdminPayments(String status, String keyword, int page, int size) {
        // 1. 관리자 권한 검증 (비관리자 요청 시 403)
        validateAdmin();

        // 2. 상태 필터(ALL -> null) 및 주문번호 검색어 정규화
        OrderStatus targetStatus = parseOrderStatusFilter(status);
        String trimmedKeyword = (keyword == null || keyword.isBlank()) ? null : keyword.trim();

        // 3. 비정상 페이지 번호/과도한 페이지 크기 요청 방어
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize);

        // 4. 전체 상태(미결제·만료·실패 포함) 대상 주문 목록 페이징 조회
        Page<Order> orderPage = orderRepository.findAdminOrders(targetStatus, trimmedKeyword, pageable);
        List<Order> orders = orderPage.getContent();

        // 조회 결과가 없으면 불필요한 하위(OrderItem/Refund) IN 쿼리를 생략하고 즉시 빈 응답 반환
        if (orders.isEmpty()) {
            return AdminPaymentPageResponse.builder()
                    .totalCount(orderPage.getTotalElements())
                    .page(orderPage.getNumber())
                    .size(orderPage.getSize())
                    .totalPages(orderPage.getTotalPages())
                    .items(List.of())
                    .build();
        }

        // 5. 주문 항목 일괄 조회 (N+1 방지, orderItemId 오름차순으로 대표 클래스 기준 고정)
        List<OrderItem> allItems = orderItemRepository.findByOrderInOrderByOrderItemIdAsc(orders);
        Map<Integer, List<OrderItem>> itemsByOrderId = allItems.stream()
                .collect(Collectors.groupingBy(oi -> oi.getOrder().getOrderId()));

        // 6. 환불 완료 이력 일괄 조회 후 주문별 가장 최근 환불 일시만 매핑 (처리일시 내림차순이므로 putIfAbsent로 최신 1건 유지)
        Map<Integer, LocalDateTime> latestRefundedAtByOrderId = new HashMap<>();
        if (!allItems.isEmpty()) {
            List<Refund> completedRefunds = refundRepository.findByOrderItemInAndStatusOrderByProcessedAtDesc(
                    allItems, RefundStatus.COMPLETED
            );
            for (Refund refund : completedRefunds) {
                Integer orderId = refund.getOrderItem().getOrder().getOrderId();
                latestRefundedAtByOrderId.putIfAbsent(orderId, refund.getProcessedAt());
            }
        }

        // 7. 목록 응답 DTO 조립
        List<AdminPaymentListItemResponse> items = orders.stream().map(order -> {
            List<OrderItem> orderItems = itemsByOrderId.getOrDefault(order.getOrderId(), List.of());
            String representativeClassName = orderItems.isEmpty() ? "" : orderItems.get(0).getClassTitle();

            return AdminPaymentListItemResponse.builder()
                    .orderNo(order.getOrderNo())
                    .buyerName(order.getUser().getName())
                    .representativeClassName(representativeClassName)
                    .totalClassCount(orderItems.size())
                    .paidAmount(Objects.requireNonNullElse(order.getFinalAmount(), 0))
                    .latestRefundedAt(latestRefundedAtByOrderId.get(order.getOrderId()))
                    .status(order.getStatus().name())
                    .build();
        }).toList();

        return AdminPaymentPageResponse.builder()
                .totalCount(orderPage.getTotalElements())
                .page(orderPage.getNumber())
                .size(orderPage.getSize())
                .totalPages(orderPage.getTotalPages())
                .items(items)
                .build();
    }

    /**
     * [GET /admin/payments/{orderNo}] 관리자 결제·환불 주문 상세 조회
     * - 외부 토스 단건 조회 API 호출 중 DB 커넥션을 점유하지 않도록 @Transactional을 선언하지 않습니다.
     * - 필요한 연관 엔티티는 Repository의 Fetch Join 쿼리로 즉시 로딩합니다.
     */
    public AdminPaymentDetailResponse getAdminPaymentDetail(String orderNo) {
        // 1. 관리자 권한 검증 (비관리자 요청 시 403)
        validateAdmin();

        // 2. 주문 및 결제·상품·환불 완료 이력 조회 (미존재 시 404)
        Order order = orderRepository.findByOrderNoWithUser(orderNo)
                .orElseThrow(() -> new ResourceNotFoundException("해당 주문을 찾을 수 없습니다."));

        Payment payment = paymentRepository.findByOrder(order).orElse(null);
        List<OrderItem> orderItems = orderItemRepository.findByOrderWithClassAndSchedule(order);
        List<Refund> completedRefunds = refundRepository.findCompletedRefundsListByOrder(
                order, RefundStatus.COMPLETED
        );

        // 3. 결제 수단(토스 API 조회 + DB 폴백), 승인 일시(미승인 건은 null), 결제 실패 사유 추출
        String paymentMethod = resolvePaymentMethod(orderNo, payment);
        LocalDateTime paidAt = (payment != null) ? payment.getApprovedAt() : null;
        String failReason = (payment != null
                && (order.getStatus() == OrderStatus.FAILED || payment.getStatus() == PaymentStatus.ABORTED))
                ? payment.getFailReason()
                : null;

        // 4. 주문·결제 금액 요약 계산 (할인 = 쿠폰 + 포인트, 잔여 = 실결제 - 누적환불)
        int totalOrderAmount = Objects.requireNonNullElse(order.getTotalAmount(), 0);
        int couponDiscount = Objects.requireNonNullElse(order.getCouponDiscount(), 0);
        int pointUsed = Objects.requireNonNullElse(order.getPointUsed(), 0);
        int discountAmount = couponDiscount + pointUsed;
        int paidAmount = Objects.requireNonNullElse(order.getFinalAmount(), 0);
        int totalRefundedAmount = completedRefunds.stream()
                .mapToInt(r -> Objects.requireNonNullElse(r.getRefundAmount(), 0))
                .sum();
        int remainingAmount = Math.max(0, paidAmount - totalRefundedAmount);

        OrderSummary orderSummary = OrderSummary.builder()
                .orderNo(order.getOrderNo())
                .status(order.getStatus().name())
                .buyerName(order.getUser().getName())
                .paymentMethod(paymentMethod)
                .paidAt(paidAt)
                .failReason(failReason)
                .totalOrderAmount(totalOrderAmount)
                .discountAmount(discountAmount)
                .paidAmount(paidAmount)
                .totalRefundedAmount(totalRefundedAmount)
                .remainingAmount(remainingAmount)
                .build();

        // 5. 포함된 클래스 목록 매핑 (ONLINE은 scheduleAt을 반드시 null로 반환)
        List<OrderItemInfo> itemInfos = orderItems.stream().map(item -> {
            ClassType classType = item.getClazz().getClassType();
            LocalDateTime scheduleAt = (classType == ClassType.OFFLINE && item.getSchedule() != null)
                    ? item.getSchedule().getStartAt()
                    : null;

            return OrderItemInfo.builder()
                    .orderItemId(item.getOrderItemId())
                    .classTitle(item.getClassTitle())
                    .classType(classType.name())
                    .scheduleAt(scheduleAt)
                    .paidAmount(Objects.requireNonNullElse(item.getFinalItemPrice(), 0))
                    .itemStatus(item.getStatus().name())
                    .build();
        }).toList();

        // 6. 환불 완료 이력 매핑 (클래스 유형 + 환불율 기준 정책 문구 동적 생성)
        List<RefundHistoryInfo> refundHistories = completedRefunds.stream().map(refund -> {
            OrderItem item = refund.getOrderItem();
            ClassType classType = item.getClazz().getClassType();
            int rate = Objects.requireNonNullElse(refund.getRefundRate(), 0);

            return RefundHistoryInfo.builder()
                    .refundId(refund.getRefundId())
                    .targetClassTitle(item.getClassTitle())
                    .refundedAt(refund.getProcessedAt())
                    .appliedPolicyText(resolveAppliedPolicyText(classType, rate))
                    .refundRate(rate)
                    .refundAmount(Objects.requireNonNullElse(refund.getRefundAmount(), 0))
                    .cancelReason(refund.getReason())
                    .build();
        }).toList();

        return AdminPaymentDetailResponse.builder()
                .orderSummary(orderSummary)
                .orderItems(itemInfos)
                .refundHistories(refundHistories)
                .build();
    }

    // =========================================================================
    // 내부 헬퍼 메서드
    // =========================================================================

    /**
     * 현재 SecurityContext의 로그인 사용자가 ADMIN 권한인지 검증합니다.
     */
    private void validateAdmin() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));

        if (user.getRole() != UserRole.ADMIN) {
            throw new AuthorizationFailureException("관리자만 이용할 수 있습니다.");
        }
    }

    /**
     * status 쿼리 파라미터를 OrderStatus로 변환합니다. (ALL 또는 미지정 시 null 반환)
     */
    private OrderStatus parseOrderStatusFilter(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status.trim())) {
            return null;
        }
        try {
            return OrderStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidStateException("유효하지 않은 주문 상태입니다: " + status);
        }
    }

    /**
     * 결제 수단 문자열을 결정합니다.
     * - 승인 이력이 있는 결제 건만 토스 단건 조회 API로 카드사/간편결제사를 조회하며,
     *   미결제 상태이거나 토스 API 호출 실패 시 DB의 payments.method 값으로 폴백합니다.
     */
    private String resolvePaymentMethod(String orderNo, Payment payment) {
        if (payment == null) {
            return null;
        }
        PaymentStatus status = payment.getStatus();
        boolean hasApprovedPayment = status == PaymentStatus.DONE
                || status == PaymentStatus.PARTIAL_CANCELED
                || status == PaymentStatus.CANCELED;

        if (hasApprovedPayment) {
            try {
                TossApproveResponse toss = paymentService.fetchTossPaymentSingle(orderNo);
                if (toss != null) {
                    return paymentService.formatPaymentMethod(toss);
                }
            } catch (Exception e) {
                log.warn("[AdminPayment] 토스 단건 조회 실패로 DB 결제수단 폴백: orderNo={}, error={}",
                        orderNo, e.getMessage());
            }
        }
        return (payment.getMethod() != null && !payment.getMethod().isBlank())
                ? payment.getMethod()
                : null;
    }

    /**
     * 클래스 유형(OFFLINE/ONLINE)과 환불율(100/50%)에 따른 환불 정책 안내 문구를 생성합니다.
     */
    private String resolveAppliedPolicyText(ClassType classType, int refundRate) {
        if (classType == ClassType.OFFLINE) {
            if (refundRate == 100) {
                return "수업 3일 전까지 전액 환불";
            }
            if (refundRate == 50) {
                return "수업 1~2일 전 50% 환불";
            }
        } else if (classType == ClassType.ONLINE) {
            if (refundRate == 100) {
                return "결제 후 10일 이내 · 미수강 전액 환불";
            }
        }
        return refundRate + "% 환불";
    }
}

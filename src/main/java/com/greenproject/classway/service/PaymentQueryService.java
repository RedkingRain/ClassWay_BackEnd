package com.greenproject.classway.service;

import com.greenproject.classway.dto.PaymentDto.*;
import com.greenproject.classway.entity.*;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.*;
import com.greenproject.classway.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 마이페이지 결제 내역, 상세 주문, 환불 내역, 영수증 조회(Read-Only) 전담 서비스.
 * 쓰기/트랜잭션 상태 변경을 담당하는 PaymentService와 책임을 분리함.
 */
@Service
@RequiredArgsConstructor
public class PaymentQueryService {

    // 서버 OS/JVM 타임존이 UTC여도 한국 시간 기준으로 조회 기본 기간을 산출하기 위한 상수
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int MAX_PAGE_SIZE = 50; // 과도한 page size 요청으로 인한 대량 조회(DoS) 방어

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final ReservationRepository reservationRepository;
    private final LectureRepository lectureRepository;
    private final PaymentService paymentService; // Query -> Command 단방향 의존

    /**
     * 1. [GET /payment/orders] 마이페이지 결제 내역 목록 조회 (기본 최근 3개월, 8건 페이징)
     * - 미결제/이탈 상태(PENDING, FAILED, EXPIRED, CANCELED)를 제외하고 실결제/환불 주문만 반환합니다.
     * - 목록 건수만큼 쿼리가 나가는 N+1 문제를 막기 위해 주문상품/결제/환불 이력을 일괄 조회해 매핑합니다.
     */
    @Transactional(readOnly = true)
    public Page<OrderListItemResponse> getMyOrders(
            LocalDate fromOrderedAt,
            LocalDate toOrderedAt,
            String statusFilter,
            Pageable pageable
    ) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));

        // 조회 기간 미전달 시 기본값: 오늘(KST) 기준 최근 3개월
        LocalDate toDate = (toOrderedAt != null) ? toOrderedAt : LocalDate.now(KST);
        LocalDate fromDate = (fromOrderedAt != null) ? fromOrderedAt : toDate.minusMonths(3);
        if (fromDate.isAfter(toDate)) {
            throw new InvalidStateException("조회 시작일은 종료일보다 이후일 수 없습니다.");
        }

        // 탭 필터(전체 / 결제완료 / 결제취소)에 따라 조회 대상 주문 상태 결정
        List<OrderStatus> targetStatuses = switch (statusFilter == null ? "ALL" : statusFilter.toUpperCase()) {
            case "PAID" -> List.of(OrderStatus.PAID, OrderStatus.PARTIAL_REFUNDED);
            case "CANCELED" -> List.of(OrderStatus.REFUNDED);
            default -> List.of(OrderStatus.PAID, OrderStatus.PARTIAL_REFUNDED, OrderStatus.REFUNDED);
        };

        // 종료일 당일 23:59:59.999까지 포함되도록 toDate.plusDays(1).atStartOfDay() 미만 조건으로 조회
        Pageable safePageable = sanitizePageable(pageable);
        Page<Order> orderPage = orderRepository.findMyOrders(
                user, targetStatuses, fromDate.atStartOfDay(), toDate.plusDays(1).atStartOfDay(), safePageable
        );

        List<Order> orders = orderPage.getContent();
        if (orders.isEmpty()) {
            return Page.empty(safePageable);
        }

        // 1) 주문별 상품 목록 일괄 조회 (대표 주문명 및 썸네일 추출용)
        List<OrderItem> allItems = orderItemRepository.findByOrderIn(orders);
        Map<Integer, List<OrderItem>> itemsByOrderId = allItems.stream()
                .collect(Collectors.groupingBy(oi -> oi.getOrder().getOrderId()));

        // 2) 주문별 결제 정보 일괄 조회 (결제 수단 추출용, 중복 키 방어 병합)
        Map<Integer, Payment> paymentByOrderId = paymentRepository.findByOrderIn(orders).stream()
                .collect(Collectors.toMap(p -> p.getOrder().getOrderId(), p -> p, (a, b) -> a));

        // 3) 주문별 가장 최근에 환불 완료된 일시만 매핑 (처리일시 내림차순이므로 putIfAbsent로 최신 1건만 유지)
        Map<Integer, LocalDateTime> latestCanceledAtByOrderId = new HashMap<>();
        if (!allItems.isEmpty()) {
            List<Refund> refunds = refundRepository.findByOrderItemInAndStatusOrderByProcessedAtDesc(
                    allItems, RefundStatus.COMPLETED
            );
            for (Refund refund : refunds) {
                Integer orderId = refund.getOrderItem().getOrder().getOrderId();
                latestCanceledAtByOrderId.putIfAbsent(orderId, refund.getProcessedAt());
            }
        }

        return orderPage.map(order -> {
            List<OrderItem> orderItems = itemsByOrderId.getOrDefault(order.getOrderId(), List.of());
            Payment payment = paymentByOrderId.get(order.getOrderId());
            String thumbnailUrl = orderItems.isEmpty() ? null : orderItems.get(0).getClazz().getThumbnailUrl();

            // 목록에서는 토스 API 호출 없이 DB의 짧은 결제 수단명(카드, 간편결제 등)을 그대로 사용
            String shortMethod = (payment != null && payment.getMethod() != null && !payment.getMethod().isBlank())
                    ? payment.getMethod()
                    : "결제 완료";

            return OrderListItemResponse.builder()
                    .orderedAt(order.getOrderedAt())
                    .orderNo(order.getOrderNo())
                    .finalAmount(order.getFinalAmount())
                    .status(order.getStatus().name())
                    .orderName(paymentService.buildOrderName(orderItems))
                    .orderType(shortMethod)
                    .canceledAt(latestCanceledAtByOrderId.get(order.getOrderId()))
                    .thumbnailUrl(thumbnailUrl)
                    .build();
        });
    }

    /**
     * 2. [GET /payment/orders/{order_no}/order_detail] 취소·환불 신청용 상세 주문 목록 조회
     * - 이미 취소된 항목은 제외하고 현재 PAID 상태인 항목만 조회합니다.
     * - 각 항목별로 환불 가능 여부, 예상 환불율(100/50/0%), 불가 사유를 계산해 반환합니다.
     */
    @Transactional(readOnly = true)
    public RefundDetailResponse getOrderDetailForRefund(String orderNo) {
        Order order = getOwnedOrder(orderNo);
        if (order.getStatus() != OrderStatus.PAID && order.getStatus() != OrderStatus.PARTIAL_REFUNDED) {
            throw new InvalidStateException("취소·환불이 가능한 주문 상태가 아닙니다.");
        }

        Payment payment = paymentRepository.findByOrder(order)
                .orElseThrow(() -> new InvalidStateException("결제 정보를 찾을 수 없습니다."));

        // 이미 취소/환불된 항목은 제외하고 현재 환불 대상이 될 수 있는 PAID 항목만 추출
        List<OrderItem> paidItems = orderItemRepository.findByOrder(order).stream()
                .filter(item -> item.getStatus() == OrderItemStatus.PAID)
                .toList();
        if (paidItems.isEmpty()) {
            return RefundDetailResponse.builder()
                    .orderNo(order.getOrderNo())
                    .orderedAt(order.getOrderedAt())
                    .items(List.of())
                    .build();
        }

        // 온라인 강의 수 및 수강 시작 여부(Reservation.firstWatchedAt) 일괄 조회
        Map<Integer, Long> lectureCountMap = getOnlineLectureCountMap(paidItems);
        Map<Integer, Reservation> reservationMap = reservationRepository.findByOrderItemIn(paidItems).stream()
                .collect(Collectors.toMap(r -> r.getOrderItem().getOrderItemId(), r -> r, (a, b) -> a));

        List<RefundDetailItemResponse> items = paidItems.stream().map(item -> {
            Reservation reservation = reservationMap.get(item.getOrderItemId());
            PaymentService.RefundPolicyResult policy = paymentService.evaluateRefundPolicy(item, payment, reservation);

            return RefundDetailItemResponse.builder()
                    .orderItemId(item.getOrderItemId())
                    .status(item.getStatus().name())
                    .thumbnailUrl(item.getClazz().getThumbnailUrl())
                    .classTitle(item.getClassTitle())
                    .classType(item.getClazz().getClassType().name())
                    .classDetail(buildClassDetailInfo(item, lectureCountMap))
                    .finalItemPrice(Objects.requireNonNullElse(item.getFinalItemPrice(), 0))
                    .refundable(policy.refundable())
                    .refundRate(policy.refundRate())
                    .nonRefundableReason(policy.reason())
                    // 쿠폰/포인트는 미개발 상태로 DB에 null이 저장될 수 있어 0으로 폴백
                    .pointDiscount(Objects.requireNonNullElse(item.getPointDiscount(), 0))
                    .couponDiscount(Objects.requireNonNullElse(item.getCouponDiscount(), 0))
                    .pointSave(Objects.requireNonNullElse(item.getPointSave(), 0))
                    .build();
        }).toList();

        return RefundDetailResponse.builder()
                .orderNo(order.getOrderNo())
                .orderedAt(order.getOrderedAt())
                .items(items)
                .build();
    }

    /**
     * 3. [GET /payment/orders/{order_no}/items] 상세 주문 내역 - 주문 항목 조회 (4건 페이징)
     * - 결제 완료(PAID) 상태인 주문 상품만 페이징 조회하며, 주문 전체 금액 요약 정보를 함께 반환합니다.
     */
    @Transactional(readOnly = true)
    public OrderItemsDetailResponse getOrderItemsDetail(String orderNo, Pageable pageable) {
        Order order = getOwnedOrder(orderNo);
        Pageable safePageable = sanitizePageable(pageable);

        // 현재 페이지의 PAID 상태 항목만 조회 후 온라인 강의 수 일괄 매핑
        Page<OrderItem> itemPage = orderItemRepository.findByOrderAndStatusOrderByOrderItemIdAsc(
                order, OrderItemStatus.PAID, safePageable
        );
        Map<Integer, Long> lectureCountMap = getOnlineLectureCountMap(itemPage.getContent());

        Page<OrderItemSummary> itemSummaries = itemPage.map(item ->
                OrderItemSummary.builder()
                        .orderItemId(item.getOrderItemId())
                        .classId(item.getClazz().getClassId())
                        .status(item.getStatus().name())
                        .classType(item.getClazz().getClassType().name())
                        .classTitle(item.getClassTitle())
                        .thumbnailUrl(item.getClazz().getThumbnailUrl())
                        .classDetail(buildClassDetailInfo(item, lectureCountMap))
                        .finalItemPrice(Objects.requireNonNullElse(item.getFinalItemPrice(), 0))
                        .build()
        );

        return OrderItemsDetailResponse.builder()
                .orderedAt(order.getOrderedAt())
                .orderNo(order.getOrderNo())
                .orderStatus(order.getStatus().name())
                .totalAmount(order.getTotalAmount())
                .couponDiscount(order.getCouponDiscount())
                .pointUsed(order.getPointUsed())
                .finalAmount(order.getFinalAmount())
                .items(itemSummaries)
                .build();
    }

    /**
     * 4. [GET /payment/orders/{order_no}/payment] 상세 결제 내역 조회
     * - 주의: 외부 토스 API(최대 15초 타임아웃) 호출 중 DB 커넥션을 점유하지 않도록 @Transactional을 선언하지 않습니다.
     * - 대신 findByOrderNoWithUser(Fetch Join)로 소유자 이메일을 즉시 검증한 뒤 토스 API를 호출합니다.
     */
    public PaymentDetailResponse getOrderPaymentDetail(String orderNo) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        Order order = orderRepository.findByOrderNoWithUser(orderNo)
                .orElseThrow(() -> new ResourceNotFoundException("해당 주문을 찾을 수 없습니다: " + orderNo));

        if (!order.getUser().getEmail().equals(email)) {
            throw new InvalidStateException("본인의 주문만 조회할 수 있습니다.");
        }
        if (order.getStatus() != OrderStatus.PAID
                && order.getStatus() != OrderStatus.PARTIAL_REFUNDED
                && order.getStatus() != OrderStatus.REFUNDED) {
            throw new InvalidStateException("결제 완료된 주문만 결제 상세를 조회할 수 있습니다.");
        }

        // 카드사/마스킹 번호("신용카드 (국민 ****1234)") 및 할부 개월 수는 DB에 없으므로 토스 단건 조회 API로 획득
        TossApproveResponse toss = paymentService.fetchTossPaymentSingle(orderNo);
        if (toss == null) {
            throw new InvalidStateException("토스페이먼츠 결제 내역을 조회할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        }

        // 카드 결제가 아니거나 installmentPlanMonths가 0이면 "일시불"로 표시
        String installment = "일시불";
        if (toss.getCard() != null && toss.getCard().getInstallmentPlanMonths() != null
                && toss.getCard().getInstallmentPlanMonths() > 0) {
            installment = toss.getCard().getInstallmentPlanMonths() + "개월";
        }

        String paymentResult = switch (toss.getStatus() != null ? toss.getStatus().toUpperCase() : "") {
            case "DONE" -> "승인 완료";
            case "CANCELED" -> "승인 취소";
            case "PARTIAL_CANCELED" -> "부분 취소";
            default -> toss.getStatus();
        };

        return PaymentDetailResponse.builder()
                .paymentMethod(paymentService.formatPaymentMethod(toss))
                .installment(installment)
                .approvedAt(toss.getApprovedAt())
                .paymentResult(paymentResult)
                .build();
    }

    /**
     * 5. [GET /payment/orders/{order_no}/refunds] 취소·환불 내역 조회 (3건 페이징)
     * - 해당 주문에서 환불 완료(COMPLETED)된 내역만 처리일시 최신순으로 페이징 조회합니다.
     */
    @Transactional(readOnly = true)
    public Page<RefundHistoryResponse> getOrderRefundHistory(String orderNo, Pageable pageable) {
        Order order = getOwnedOrder(orderNo);
        Pageable safePageable = sanitizePageable(pageable);

        Page<Refund> refundPage = refundRepository.findCompletedRefundsByOrder(
                order, RefundStatus.COMPLETED, safePageable
        );

        return refundPage.map(refund ->
                RefundHistoryResponse.builder()
                        .classTitle(refund.getOrderItem().getClassTitle())
                        .requestedAt(refund.getRequestedAt())
                        .processedAt(refund.getProcessedAt())
                        .reason(refund.getReason())
                        // 50% 위약금 환불 시 원래 상품 결제액(cancelAmount)과 실제 환불액(refundAmount)을 구분해 반환
                        .cancelAmount(Objects.requireNonNullElse(refund.getOrderItem().getFinalItemPrice(), 0))
                        .refundAmount(refund.getRefundAmount())
                        .refundRate(refund.getRefundRate())
                        .refundStatus("환불 완료")
                        .build()
        );
    }

    /**
     * 6. [GET /payment/orders/{order_no}/receipt] 영수증 조회
     * - 결제 완료/환불된 주문에 한해 DB에 저장된 토스페이먼츠 영수증 URL을 반환합니다.
     */
    @Transactional(readOnly = true)
    public ReceiptResponse getOrderReceipt(String orderNo) {
        Order order = getOwnedOrder(orderNo);
        if (order.getStatus() != OrderStatus.PAID
                && order.getStatus() != OrderStatus.PARTIAL_REFUNDED
                && order.getStatus() != OrderStatus.REFUNDED) {
            throw new InvalidStateException("결제 완료된 주문만 영수증을 조회할 수 있습니다.");
        }

        Payment payment = paymentRepository.findByOrder(order)
                .orElseThrow(() -> new ResourceNotFoundException("결제 정보를 찾을 수 없습니다."));

        if (payment.getReceiptUrl() == null || payment.getReceiptUrl().isBlank()) {
            throw new ResourceNotFoundException("영수증 주소가 존재하지 않습니다.");
        }

        return ReceiptResponse.builder()
                .receiptUrl(payment.getReceiptUrl())
                .build();
    }

    // =========================================================================
    // 내부 공통 헬퍼
    // =========================================================================

    /**
     * 주문번호로 주문을 조회하고, 현재 로그인한 사용자가 해당 주문의 소유자인지 검증합니다.
     * (타인의 주문번호 추측을 통한 무단 조회/IDOR 차단)
     */
    private Order getOwnedOrder(String orderNo) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new ResourceNotFoundException("해당 주문을 찾을 수 없습니다: " + orderNo));
        if (!order.getUser().getEmail().equals(email)) {
            throw new InvalidStateException("본인의 주문만 조회할 수 있습니다.");
        }
        return order;
    }

    /**
     * 클라이언트의 비정상적인 page size 요청(예: size=99999) 및 임의 sort 파라미터를 방어합니다.
     * - Repository JPQL에 ORDER BY가 고정되어 있으므로 Sort는 제거해 충돌/500 에러를 방지합니다.
     */
    private Pageable sanitizePageable(Pageable pageable) {
        int safeSize = Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE);
        return PageRequest.of(pageable.getPageNumber(), safeSize);
    }

    /**
     * 주문 상품 목록 중 온라인(ONLINE) 클래스의 ID만 추려 VOD 총 강의 수를 일괄 조회합니다.
     * - 온라인 클래스가 하나도 없으면 불필요한 DB 쿼리 없이 빈 Map을 반환합니다.
     */
    private Map<Integer, Long> getOnlineLectureCountMap(List<OrderItem> items) {
        List<Integer> onlineClassIds = items.stream()
                .map(OrderItem::getClazz)
                .filter(c -> c.getClassType() == ClassType.ONLINE)
                .map(ClassEntity::getClassId)
                .distinct()
                .toList();
        if (onlineClassIds.isEmpty()) {
            return Map.of();
        }
        return lectureRepository.countLecturesByClassIds(onlineClassIds).stream()
                .collect(Collectors.toMap(
                        LectureRepository.LectureCountProjection::getClassId,
                        LectureRepository.LectureCountProjection::getLectureCount
                ));
    }

    /**
     * 강의 유형(ONLINE / OFFLINE)에 맞춰 상세 정보 DTO(ClassDetailInfo)를 조립합니다.
     * - 온라인: 총 VOD 강의 수, 수강 가능 일수(accessDays), 인원 수(quantity)
     * - 오프라인: 수업 시작 일시, 진행 시간, 주소, 지역, 인원 수(quantity)
     */
    private ClassDetailInfo buildClassDetailInfo(OrderItem item, Map<Integer, Long> lectureCountMap) {
        ClassEntity clazz = item.getClazz();
        if (clazz.getClassType() == ClassType.ONLINE) {
            return ClassDetailInfo.builder()
                    .lectureCount(lectureCountMap.getOrDefault(clazz.getClassId(), 0L))
                    .accessDays(clazz.getAccessDays())
                    .quantity(item.getQuantity())
                    .build();
        }
        ClassSchedule schedule = item.getSchedule();
        return ClassDetailInfo.builder()
                .scheduleStartAt(schedule != null ? schedule.getStartAt() : null)
                .runningTime(schedule != null ? schedule.getRunningTime() : null)
                .address(clazz.getAddress())
                .region(clazz.getRegion())
                .quantity(item.getQuantity())
                .build();
    }
}

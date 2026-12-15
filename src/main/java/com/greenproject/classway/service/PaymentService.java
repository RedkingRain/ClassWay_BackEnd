package com.greenproject.classway.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.greenproject.classway.dto.PaymentDto.*;
import com.greenproject.classway.entity.*;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.*;
import com.greenproject.classway.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    public record RefundPolicyResult(boolean refundable, int refundRate, String reason) {}

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final PaymentRepository paymentRepository;
    private final ClassEntityRepository classEntityRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final ReservationRepository reservationRepository;
    private final CartItemRepository cartItemRepository;
    private final RefundRepository refundRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;

    @Value("${spring.toss.secret:test_sk_default}")
    private String tossSecretKey;

    // 타임아웃이 설정된 RestClient (Connect 3s, Read 12s)
    protected RestClient createTimeoutRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(12));
        return RestClient.builder().requestFactory(factory).build();
    }

    // 내부 호출(Self-Invocation) 시에도 실제 독립 트랜잭션(REQUIRES_NEW)을 보장하는 헬퍼
    private <T> T executeInNewTransaction(Supplier<T> action) {
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            return template.execute(status -> action.get());
        }
        return action.get();
    }

    /**
     * 반환값이 없는 작업을 독립 트랜잭션(REQUIRES_NEW)으로 실행하는 헬퍼
     */
    private void runInNewTransaction(Runnable action) {
        executeInNewTransaction(() -> {
            action.run();
            return null;
        });
    }

    // 결제 준비 및 10분 유효 대기 주문 생성
    @Transactional
    public ReadyResponse readyOrder(ReadyRequest request) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        // 탈퇴와 같은 회원 행을 먼저 잠가, 탈퇴 검사 중 새 결제 대기 주문이 생기지 않게 한다.
        User user = userRepository.findByEmailForUpdate(email)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
        if (user.getStatus() != UserState.ACTIVE) {
            throw new InvalidStateException("사용할 수 없는 계정입니다.");
        }

        // 이전 PENDING 주문 정리 (단, IN_PROGRESS/DONE 건은 제외하고 Soft-Cancel 처리)
        List<Order> existingPendingOrders = orderRepository.findByUserAndStatus(user, OrderStatus.PENDING);
        for (Order o : existingPendingOrders) {
            Order lockedOrder = orderRepository.findByOrderNoWithLock(o.getOrderNo()).orElse(null);
            if (lockedOrder == null || lockedOrder.getStatus() != OrderStatus.PENDING) {
                continue;
            }
            Payment p = paymentRepository.findByOrder(lockedOrder).orElse(null);
            if (p != null && p.getStatus() != PaymentStatus.READY) {
                continue; // IN_PROGRESS, DONE 등은 보존
            }

            lockedOrder.setStatus(OrderStatus.CANCELED);
            orderRepository.save(lockedOrder);

            List<OrderItem> pendingItems = orderItemRepository.findByOrder(lockedOrder);
            for (OrderItem pendingItem : pendingItems) {
                pendingItem.setStatus(OrderItemStatus.CANCELED);
            }
            orderItemRepository.saveAll(pendingItems);

            if (p != null) {
                p.setStatus(PaymentStatus.ABORTED);
                p.setFailReason("REPLACED_BY_NEW_ORDER");
                paymentRepository.save(p);
            }
        }

        long calculatedTotalAmount = 0;
        List<OrderItem> orderItemsToSave = new ArrayList<>();
        String firstClassTitle = null;
        // 한 주문에 같은 일정이 여러 번 들어 있으면, 인원을 모두 더해서 정원을 넘는지 확인하려고 일정별 인원을 모아 둠
        Map<Integer, Integer> requestedBySchedule = new HashMap<>();
        // 같은 주문 안에 동일 온라인 클래스를 중복으로 담지 못하게 검사
        Set<Integer> requestedOnlineClassIds = new HashSet<>();

        // TSID 기반 고유 주문번호 생성 및 10분 유효 대기 주문 엔티티 초기화
        String orderNo = TsidUtil.generateOrderNo();

        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUser(user);
        order.setStatus(OrderStatus.PENDING);
        order.setExpiresAt(LocalDateTime.now().plusMinutes(10)); // 10분 만료 시간 부여

        // 주문 상품별 판매 상태 검증, 오프라인 정원 확인 및 주문 총액 합산
        for (ItemRequest itemReq : request.getItems()) {
            ClassEntity clazz = classEntityRepository.findById(itemReq.getClassId())
                    .orElseThrow(() -> new InvalidStateException("구매할 수 없는 클래스가 존재합니다."));

            if (clazz.getStatus() != ClassStatus.PUBLISHED) {
                throw new InvalidStateException("구매할 수 없는 클래스가 존재합니다.");
            }

            if (firstClassTitle == null) {
                firstClassTitle = clazz.getTitle();
            }

            ClassSchedule schedule = null;
            if (clazz.getClassType() == ClassType.ONLINE) {
                if (itemReq.getQuantity() == null || itemReq.getQuantity() != 1) {
                    throw new InvalidStateException("온라인 클래스는 1개만 구매할 수 있습니다.");
                }
                if (!requestedOnlineClassIds.add(clazz.getClassId())) {
                    throw new InvalidStateException("동일한 온라인 클래스는 한 번에 1개만 구매할 수 있습니다.");
                }
                if (reservationRepository.existsByUser_EmailAndClazz_ClassIdAndStatus(
                        user.getEmail(), clazz.getClassId(), ReservationStatus.RESERVED)) {
                    throw new ResourceConflictException("이미 수강 중인 클래스입니다.");
                }
            } else if (clazz.getClassType() == ClassType.OFFLINE) {
                if (itemReq.getScheduleId() == null) {
                    throw new InvalidStateException("오프라인 클래스는 일정을 선택해야 합니다.");
                }

                // 다른 클래스의 일정 번호를 끼워 넣지 못하게 이 클래스의 일정인지 확인 (장바구니와 같은 규칙)
                schedule = classScheduleRepository.findById(itemReq.getScheduleId())
                        .filter((s) -> s.getClazz().getClassId().equals(clazz.getClassId()))
                        .orElseThrow(() -> new InvalidStateException("구매할 수 없는 클래스가 존재합니다."));

                if (!schedule.getStartAt().isAfter(LocalDateTime.now(KST))) {
                    throw new InvalidStateException("이미 시작된 회차입니다.");
                }
                if (schedule.getStatus() != ScheduleStatus.OPEN) {
                    throw new InvalidStateException("구매할 수 없는 클래스가 존재합니다.");
                }

                int reservedCount = orderItemRepository.countReservedCapacity(schedule.getScheduleId());
                int remaining = schedule.getCapacity() - reservedCount;
                int requested = requestedBySchedule.getOrDefault(schedule.getScheduleId(), 0) + itemReq.getQuantity();
                requestedBySchedule.put(schedule.getScheduleId(), requested);

                if (remaining <= 0 || remaining < requested) {
                    throw new InvalidStateException("이미 마감된 클래스가 있습니다.");
                }
            }

            int itemPrice = (clazz.getSalePrice() != null) ? clazz.getSalePrice() : clazz.getPrice();
            long itemTotalPrice = (long) itemPrice * itemReq.getQuantity();
            calculatedTotalAmount += itemTotalPrice;
            // int 범위를 넘으면 금액이 잘려 싸게 결제될 수 있어서 저장 전에 막음
            if (calculatedTotalAmount > Integer.MAX_VALUE) {
                throw new InvalidStateException("결제할 수 있는 금액을 넘었습니다.");
            }

            OrderItem orderItem = new OrderItem();
            orderItem.setOrder(order);
            orderItem.setClazz(clazz);
            orderItem.setSchedule(schedule);
            orderItem.setClassTitle(clazz.getTitle());
            orderItem.setPrice(itemPrice);
            orderItem.setQuantity(itemReq.getQuantity());
            orderItem.setFinalItemPrice((int) itemTotalPrice);
            orderItem.setStatus(OrderItemStatus.PENDING);

            orderItemsToSave.add(orderItem);
        }

        // 포인트 기능 개발 전까지는 사용 금지 (잔액 확인, 차감 로직이 없어 결제 금액 조작 가능)
        if (request.getUsePoint() != null && request.getUsePoint() != 0) {
            throw new InvalidStateException("포인트 사용은 아직 지원하지 않습니다.");
        }

        // 최종 결제 금액(포인트 차감 후 최소 0원) 계산 및 Order / OrderItem / Payment(READY) 일괄 저장
        int finalAmount = Math.max(0, (int) calculatedTotalAmount - (request.getUsePoint() != null ? request.getUsePoint() : 0));

        order.setTotalAmount((int) calculatedTotalAmount);
        order.setCouponDiscount(0);
        order.setPointUsed(request.getUsePoint() != null ? request.getUsePoint() : 0);
        order.setFinalAmount(finalAmount);

        orderRepository.save(order);
        orderItemRepository.saveAll(orderItemsToSave);

        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setAmount(finalAmount);
        payment.setStatus(PaymentStatus.READY);
        paymentRepository.save(payment);

        // 토스 SDK 결제창 호출용 대표 주문명 생성 및 응답 반환
        int extraCount = request.getItems().size() - 1;
        String orderName = (extraCount > 0) ? firstClassTitle + " 외 " + extraCount + "건" : firstClassTitle;

        return ReadyResponse.builder()
                .orderNo(orderNo)
                .orderName(orderName)
                .amount(finalAmount)
                .customerName(user.getName())
                .customerEmail(user.getEmail())
                .build();
    }

    // 최종 결제 승인 API (5가지 케이스 분기)
    public ConfirmResponse confirmOrder(ConfirmRequest request) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();

        // 1. 승인 전 선점 트랜잭션: 비관적 락으로 상태 검증 후 IN_PROGRESS 선점 커밋
        ConfirmResponse earlyResponse = executeInNewTransaction(() -> {
            Order lockedOrder = orderRepository.findByOrderNoWithLock(request.getOrder_no())
                    .orElseThrow(() -> new InvalidStateException("존재하지 않는 주문입니다."));

            if (!lockedOrder.getUser().getEmail().equals(email)) {
                throw new InvalidStateException("본인의 주문만 결제할 수 있습니다.");
            }

            if (!lockedOrder.getFinalAmount().equals(request.getAmount())) {
                throw new InvalidStateException("결제 진행 정보가 일치하지 않습니다. 다시 시도해주세요.");
            }

            Payment lockedPayment = paymentRepository.findByOrder(lockedOrder)
                    .orElseThrow(() -> new InvalidStateException("결제 대기 정보가 존재하지 않습니다."));

            // [멱등성 방어] 이미 결제 완료(PAID)된 주문으로 중복 승인 요청이 들어온 경우 즉시 성공 응답 반환
            if (lockedOrder.getStatus() == OrderStatus.PAID && lockedPayment.getStatus() == PaymentStatus.DONE) {
                List<OrderItem> orderItems = orderItemRepository.findByOrder(lockedOrder);
                return buildCompletedResponseFromDb(lockedOrder, lockedPayment, orderItems);
            }

            // 예약 확정에 실패한 주문은 결제 승인 대신 미완료 취소 상태만 반환한다.
            if ("RESERVATION_FAILED".equals(lockedPayment.getFailReason())
                    || "AUTO_CANCEL_RETRY_NEEDED".equals(lockedPayment.getFailReason())) {
                return buildReservationFailedResponse(lockedOrder, lockedPayment, "예약을 확정하지 못했습니다.");
            }

            // [중복 승인 방어] 이미 다른 요청이 토스 승인 API를 호출 중(IN_PROGRESS)인 경우
            if (lockedPayment.getStatus() == PaymentStatus.IN_PROGRESS) {
                return ConfirmResponse.builder()
                        .orderNo(lockedOrder.getOrderNo())
                        .amount(lockedOrder.getFinalAmount())
                        .status("PROCESSING")
                        .paymentStatus("처리 중")
                        .message("결제가 처리 중입니다. 잠시 후 상태를 다시 확인해 주세요.")
                        .build();
            }

            // [사전 검증] DB 서버 시간 기준 10분 유효시간 만료 여부 확인
            boolean isExpired = orderRepository.isOrderExpiredByDbTime(lockedOrder.getOrderNo());
            if (isExpired || lockedOrder.getStatus() == OrderStatus.EXPIRED) {
                if (lockedOrder.getStatus() == OrderStatus.PENDING) {
                    lockedOrder.setStatus(OrderStatus.EXPIRED);
                    orderRepository.save(lockedOrder);
                    List<OrderItem> expiredItems = orderItemRepository.findByOrder(lockedOrder);
                    for (OrderItem item : expiredItems) {
                        item.setStatus(OrderItemStatus.EXPIRED);
                    }
                    orderItemRepository.saveAll(expiredItems);
                    lockedPayment.setStatus(PaymentStatus.ABORTED);
                    lockedPayment.setFailReason("ORDER_EXPIRED");
                    paymentRepository.save(lockedPayment);
                }
                return ConfirmResponse.builder()
                        .orderNo(lockedOrder.getOrderNo())
                        .amount(lockedOrder.getFinalAmount())
                        .status("EXPIRED")
                        .errorCode("ORDER_EXPIRED")
                        .errorMessage("결제 유효시간(10분)이 만료되었습니다. 다시 시도해 주세요.")
                        .build();
            }

            if (lockedOrder.getStatus() != OrderStatus.PENDING || lockedPayment.getStatus() != PaymentStatus.READY) {
                throw new InvalidStateException("결제 가능한 상태의 주문이 아닙니다.");
            }

            // 준비 시점에는 열려 있었어도 수업 시작 후에는 승인 요청을 보내지 않는다.
            if (orderItemRepository.existsByOrderAndSchedule_StartAtLessThanEqual(lockedOrder, LocalDateTime.now(KST))) {
                throw new InvalidStateException("이미 시작된 회차입니다.");
            }

            // 주문 준비 뒤 관리자가 판매를 중지했으면 토스 승인 전에 차단한다.
            for (OrderItem item : orderItemRepository.findByOrder(lockedOrder)) {
                ClassEntity currentClass = classEntityRepository.findById(item.getClazz().getClassId())
                        .orElseThrow(() -> new InvalidStateException("구매할 수 없는 클래스가 존재합니다."));
                if (currentClass.getStatus() != ClassStatus.PUBLISHED) {
                    throw new InvalidStateException("판매 상태가 변경된 클래스가 있습니다. 결제를 다시 진행해 주세요.");
                }
            }

            // 토스 승인 호출 전 IN_PROGRESS 선점 커밋 (동시 중복 승인/취소/만료/새 주문 삭제 차단)
            lockedPayment.setPaymentKey(request.getPaymentKey());
            lockedPayment.setStatus(PaymentStatus.IN_PROGRESS);
            paymentRepository.save(lockedPayment);
            return null;
        });

        if (earlyResponse != null) {
            if ("RESERVATION_FAILED".equals(earlyResponse.getStatus())
                    && "취소 진행 중".equals(earlyResponse.getCancelStatus())) {
                Order retryOrder = orderRepository.findByOrderNo(request.getOrder_no()).orElse(null);
                Payment retryPayment = retryOrder != null ? paymentRepository.findByOrder(retryOrder).orElse(null) : null;
                if (retryPayment != null && "AUTO_CANCEL_RETRY_NEEDED".equals(retryPayment.getFailReason())) {
                    retryPendingAutoCancel(retryPayment);
                    return buildReservationFailedResponse(retryOrder, retryPayment, "예약을 확정하지 못했습니다.");
                }
            }
            return earlyResponse;
        }

        Order order = orderRepository.findByOrderNo(request.getOrder_no())
                .orElseThrow(() -> new InvalidStateException("존재하지 않는 주문입니다."));
        Payment payment = paymentRepository.findByOrder(order)
                .orElseThrow(() -> new InvalidStateException("결제 대기 정보가 존재하지 않습니다."));

        String authValue = Base64.getEncoder().encodeToString((tossSecretKey + ":").getBytes(StandardCharsets.UTF_8));
        RestClient restClient = createTimeoutRestClient();

        try {
            // 토스페이먼츠 결제 승인 API 호출
            TossApproveResponse tossResponse = restClient.post()
                    .uri("https://api.tosspayments.com/v1/payments/confirm")
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + authValue)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "paymentKey", request.getPaymentKey(),
                            "orderId", request.getOrder_no(),
                            "amount", request.getAmount()
                    ))
                    .retrieve()
                    .body(TossApproveResponse.class);

            // CASE 1: 승인 성공 -> DB 예약 확정 처리 (독립 트랜잭션 보장)
            return completeReservationSafely(order, payment, request.getPaymentKey(), tossResponse);

        } catch (HttpStatusCodeException e) {
            // CASE 2: 토스 승인 거절 (4xx/5xx)
            String responseBody = e.getResponseBodyAsString();
            String errorCode = "PAYMENT_FAILED";
            String errorMessage = "결제 승인이 거절되었습니다.";

            try {
                TossApproveResponse errResp = objectMapper.readValue(responseBody, TossApproveResponse.class);
                if (errResp.getFailure() != null) {
                    errorCode = errResp.getFailure().getCode();
                    errorMessage = errResp.getFailure().getMessage();
                } else if (errResp.getCode() != null) {
                    errorCode = errResp.getCode();
                    if (errResp.getMessage() != null) {
                        errorMessage = errResp.getMessage();
                    }
                }
            } catch (Exception ignored) {}

            if ("ALREADY_PROCESSED_PAYMENT".equalsIgnoreCase(errorCode)) {
                TossApproveResponse checkResponse = fetchTossPaymentSingle(order.getOrderNo());
                if (checkResponse != null && "DONE".equalsIgnoreCase(checkResponse.getStatus())) {
                    return completeReservationSafely(order, payment, request.getPaymentKey(), checkResponse);
                }
                if (checkResponse == null) {
                    handlePaymentInProgress(payment, request.getPaymentKey());
                    return buildProcessingResponse(order);
                }
            }

            if ("EXCEED_MAX_AUTH_TIME".equalsIgnoreCase(errorCode)) {
                handleOrderExpired(order, payment);
                return ConfirmResponse.builder()
                        .orderNo(order.getOrderNo())
                        .amount(order.getFinalAmount())
                        .status("EXPIRED")
                        .errorCode(errorCode)
                        .errorMessage(errorMessage)
                        .build();
            }

            handlePaymentFailed(order, payment, request.getPaymentKey(), errorMessage);
            return ConfirmResponse.builder()
                    .orderNo(order.getOrderNo())
                    .amount(order.getFinalAmount())
                    .status("PAYMENT_FAILED")
                    .errorCode(errorCode)
                    .errorMessage(errorMessage)
                    .build();

        } catch (ResourceAccessException e) {
            // CASE 3: 토스 응답 지연 (타임아웃) -> 단건 조회 시도
            log.warn("[PaymentConfirm] 토스 승인 타임아웃 발생 -> 단건 조회 1회 시도: orderNo={}", order.getOrderNo());
            TossApproveResponse checkResponse = fetchTossPaymentSingle(order.getOrderNo());

            if (checkResponse != null && "DONE".equalsIgnoreCase(checkResponse.getStatus())) {
                return completeReservationSafely(order, payment, request.getPaymentKey(), checkResponse);
            }

            // 조회도 불가한 경우: IN_PROGRESS 유지
            handlePaymentInProgress(payment, request.getPaymentKey());
            return buildProcessingResponse(order);
        }
    }

    // 토스 승인 성공 확인 후 DB 확정 처리에만 예외 격리 적용 (승인 전 예외는 그대로 전파)
    private ConfirmResponse completeReservationSafely(Order order, Payment payment, String paymentKey, TossApproveResponse tossResponse) {
        try {
            return completeReservationInTx(order, payment, paymentKey, tossResponse);
        } catch (RuntimeException e) {
            log.error("[PaymentConfirm] 승인 후 확정 처리 중 예외 발생 -> PROCESSING 유지: orderNo={}", order.getOrderNo(), e);
            return buildProcessingResponse(order);
        }
    }

    private ConfirmResponse buildProcessingResponse(Order order) {
        return ConfirmResponse.builder()
                .orderNo(order.getOrderNo())
                .amount(order.getFinalAmount())
                .status("PROCESSING")
                .paymentStatus("처리 중")
                .message("결제가 처리 중입니다. 잠시 후 상태를 다시 확인해 주세요.")
                .build();
    }

    // [독립 트랜잭션] DB 예약 확정 및 정원 초과 시 토스 자동 롤백
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ConfirmResponse completeReservationInTx(Order order, Payment payment, String paymentKey, TossApproveResponse tossResponse) {
        return executeInNewTransaction(() -> {
            // 관리자 판매 중지와 락 순서를 맞춘다: 클래스 행을 먼저, 주문 행을 나중에 잠근다.
            Map<Integer, String> lockedStatuses = new HashMap<>();
            List<OrderItem> initialOrderItems = orderItemRepository.findByOrder(order);
            initialOrderItems.stream()
                    .map(item -> item.getClazz().getClassId()).distinct().sorted()
                    .forEach(classId -> lockedStatuses.put(classId,
                            classEntityRepository.findStatusForUpdate(classId)
                                    .orElseThrow(() -> new InvalidStateException("구매할 수 없는 클래스가 존재합니다."))));
            // readyOrder(User -> Order)와 동일한 락 순서를 유지해 데드락을 방지하고, 온라인 클래스 동시 확정을 직렬화한다.
            boolean hasOnlineItem = initialOrderItems.stream()
                    .anyMatch(item -> item.getClazz().getClassType() == ClassType.ONLINE);
            if (hasOnlineItem && order.getUser() != null && order.getUser().getEmail() != null) {
                userRepository.findByEmailForUpdate(order.getUser().getEmail())
                        .orElseThrow(() -> new InvalidStateException("사용자 정보를 찾을 수 없습니다."));
            }
            // 독립 트랜잭션 내부에서 Order 행에 비관적 락을 걸고 DB의 최신 상태를 다시 조회 (동시 중복 요청 직렬화)
            Order lockedOrder = orderRepository.findByOrderNoWithLock(order.getOrderNo())
                    .orElseThrow(() -> new InvalidStateException("존재하지 않는 주문입니다."));
            Payment lockedPayment = paymentRepository.findByOrder(lockedOrder)
                    .orElseThrow(() -> new InvalidStateException("결제 정보를 찾을 수 없습니다."));

            // [멱등성 방어 1] 먼저 락을 잡은 스레드가 이미 PAID/DONE으로 확정을 끝냈다면 중복 INSERT 없이 즉시 성공 응답 반환
            if (lockedOrder.getStatus() == OrderStatus.PAID && lockedPayment.getStatus() == PaymentStatus.DONE) {
                List<OrderItem> existingItems = orderItemRepository.findByOrder(lockedOrder);
                return buildCompletedResponseFromDb(lockedOrder, lockedPayment, existingItems);
            }

            // [멱등성 방어 2] 앞선 요청에서 예약 확정에 실패했다면 저장된 결제 취소 상태를 반환한다.
            if ("RESERVATION_FAILED".equals(lockedPayment.getFailReason()) || "AUTO_CANCEL_RETRY_NEEDED".equals(lockedPayment.getFailReason())) {
                return buildReservationFailedResponse(lockedOrder, lockedPayment, "예약을 확정하지 못했습니다.");
            }

            // [상태 검증] 승인 처리 중 이미 취소(CANCELED) 또는 만료(EXPIRED)된 주문이면 예약 확정 대신 자동 환불
            if (lockedOrder.getStatus() != OrderStatus.PENDING) {
                log.warn("[PaymentConfirm] PENDING이 아닌 주문에 대한 승인 감지 -> 자동 결제 취소 실행: orderNo={}, status={}",
                        lockedOrder.getOrderNo(), lockedOrder.getStatus());
                boolean isCancelDone = tryAutoCancelTossPayment(
                        paymentKey, "주문 상태(" + lockedOrder.getStatus() + ")로 인한 결제 자동 환불", 2
                );
                lockedPayment.setPaymentKey(paymentKey);
                lockedPayment.setStatus(isCancelDone ? PaymentStatus.CANCELED : PaymentStatus.DONE);
                lockedPayment.setFailReason(isCancelDone ? "RESERVATION_FAILED" : "AUTO_CANCEL_RETRY_NEEDED");
                paymentRepository.save(lockedPayment);
                return buildReservationFailedResponse(lockedOrder, lockedPayment,
                        "주문이 취소 또는 만료되어 예약을 확정하지 못했습니다.");
            }

            List<OrderItem> orderItems = orderItemRepository.findByOrder(lockedOrder);
            Map<Integer, ClassSchedule> lockedSchedules = new HashMap<>();

            // 토스 승인과 동시에 판매 중지가 일어날 수 있으므로 클래스 행을 잠그고 다시 확인한다.
            for (OrderItem item : orderItems) {
                String status = lockedStatuses.get(item.getClazz().getClassId());
                if (!ClassStatus.PUBLISHED.name().equals(status)) {
                    boolean isCancelDone = tryAutoCancelTossPayment(
                            paymentKey, "판매 중지로 인한 결제 자동 환불", 2);
                    lockedOrder.setStatus(OrderStatus.CANCELED);
                    orderRepository.save(lockedOrder);
                    for (OrderItem oi : orderItems) oi.setStatus(OrderItemStatus.CANCELED);
                    orderItemRepository.saveAll(orderItems);
                    lockedPayment.setPaymentKey(paymentKey);
                    lockedPayment.setStatus(isCancelDone ? PaymentStatus.CANCELED : PaymentStatus.DONE);
                    lockedPayment.setFailReason(isCancelDone ? "RESERVATION_FAILED" : "AUTO_CANCEL_RETRY_NEEDED");
                    paymentRepository.save(lockedPayment);
                    return buildReservationFailedResponse(lockedOrder, lockedPayment,
                            "판매 중지된 클래스가 있어 예약을 확정하지 못했습니다.");
                }
            }

            // 0. 온라인 클래스 중복 수강 원자적 재검증 (동시 readyOrder/결제 확정 우회 방지)
            for (OrderItem item : orderItems) {
                if (item.getClazz().getClassType() == ClassType.ONLINE
                        && reservationRepository.existsByUser_EmailAndClazz_ClassIdAndStatus(
                                lockedOrder.getUser().getEmail(), item.getClazz().getClassId(), ReservationStatus.RESERVED)) {
                    log.warn("[PaymentConfirm] 온라인 클래스 중복 수강 감지 -> 결제 자동 취소: orderNo={}, classId={}",
                            lockedOrder.getOrderNo(), item.getClazz().getClassId());
                    boolean isCancelDone = tryAutoCancelTossPayment(
                            paymentKey, "온라인 클래스 중복 결제로 인한 자동 환불", 2);
                    lockedOrder.setStatus(OrderStatus.CANCELED);
                    orderRepository.save(lockedOrder);
                    for (OrderItem oi : orderItems) oi.setStatus(OrderItemStatus.CANCELED);
                    orderItemRepository.saveAll(orderItems);
                    lockedPayment.setPaymentKey(paymentKey);
                    lockedPayment.setStatus(isCancelDone ? PaymentStatus.CANCELED : PaymentStatus.DONE);
                    lockedPayment.setFailReason(isCancelDone ? "RESERVATION_FAILED" : "AUTO_CANCEL_RETRY_NEEDED");
                    paymentRepository.save(lockedPayment);
                    return buildReservationFailedResponse(lockedOrder, lockedPayment,
                            "이미 수강 중인 온라인 클래스가 있어 예약을 확정하지 못했습니다.");
                }
            }

            // 1. 오프라인 클래스 정원 비관적 락 재검증
            // 한 주문에 같은 일정이 여러 번 들어 있으면, 인원을 모두 더해서 정원을 넘는지 확인
            Map<Integer, Integer> addedBySchedule = new HashMap<>();
            for (OrderItem item : orderItems) {
                if (item.getSchedule() != null) {
                    Integer scheduleId = item.getSchedule().getScheduleId();
                    ClassSchedule schedule = classScheduleRepository.findByIdWithLock(scheduleId)
                            .orElseThrow(() -> new InvalidStateException("스케줄 정보를 찾을 수 없습니다."));
                    lockedSchedules.put(scheduleId, schedule);

                    int currentReserved = schedule.getReservedCount() != null ? schedule.getReservedCount() : 0;
                    int added = addedBySchedule.getOrDefault(scheduleId, 0) + item.getQuantity();
                    addedBySchedule.put(scheduleId, added);
                    // 승인 대기 중 시작 또는 취소된 회차에도 좌석을 배정하지 않는다.
                    boolean closed = schedule.getStatus() == ScheduleStatus.CANCELED
                            || schedule.getStatus() == ScheduleStatus.DONE
                            || !schedule.getStartAt().isAfter(LocalDateTime.now(KST));
                    if (closed || currentReserved + added > schedule.getCapacity()) {
                        String reason = closed ? "회차 마감" : "정원 초과";
                        log.warn("[PaymentConfirm] {}에 따른 결제 자동 취소: orderNo={}", reason, lockedOrder.getOrderNo());
                        boolean isCancelDone = tryAutoCancelTossPayment(
                                paymentKey, reason + "에 따른 예약 확정 실패 자동 환불", 2
                        );

                        // 주문과 상품은 취소하고, 결제는 승인 취소 성공 여부에 맞춰 갱신한다.
                        lockedOrder.setStatus(OrderStatus.CANCELED);
                        orderRepository.save(lockedOrder);

                        for (OrderItem oi : orderItems) {
                            oi.setStatus(OrderItemStatus.CANCELED);
                        }
                        orderItemRepository.saveAll(orderItems);

                        lockedPayment.setPaymentKey(paymentKey);
                        if (isCancelDone) {
                            lockedPayment.setStatus(PaymentStatus.CANCELED);
                            lockedPayment.setFailReason("RESERVATION_FAILED");
                        } else {
                            // 즉시 취소에서 DONE이 확인되지 않은 경우 -> 스케줄러가 1분 주기로 재환불 호출하도록 마킹
                            lockedPayment.setStatus(PaymentStatus.DONE);
                            lockedPayment.setFailReason("AUTO_CANCEL_RETRY_NEEDED");
                        }
                        paymentRepository.save(lockedPayment);

                        return buildReservationFailedResponse(lockedOrder, lockedPayment,
                                reason + " 때문에 예약을 확정하지 못했습니다.");
                    }
                }
            }

            // 2. 예약 확정 성공 처리
            lockedOrder.setStatus(OrderStatus.PAID);
            orderRepository.save(lockedOrder);

            for (OrderItem item : orderItems) {
                item.setStatus(OrderItemStatus.PAID);
            }
            orderItemRepository.saveAll(orderItems);

            // 토스 승인 일시 파싱 및 결제 완료(DONE) 정보 반영
            LocalDateTime approvedAt = (tossResponse != null && tossResponse.getApprovedAt() != null)
                    ? OffsetDateTime.parse(tossResponse.getApprovedAt()).toLocalDateTime()
                    : LocalDateTime.now();

            lockedPayment.setPaymentKey(paymentKey);
            lockedPayment.setMethod(tossResponse != null ? tossResponse.getMethod() : "CARD");
            lockedPayment.setStatus(PaymentStatus.DONE);
            lockedPayment.setFailReason(null);
            lockedPayment.setApprovedAt(approvedAt);
            if (tossResponse != null && tossResponse.getReceipt() != null) {
                lockedPayment.setReceiptUrl(tossResponse.getReceipt().getUrl());
            }
            paymentRepository.save(lockedPayment);

            // 3. 수강 예약(Reservation) 일괄 생성, 오프라인 스케줄 정원 차감 및 만석(FULL) 전환
            List<Reservation> reservationsToSave = new ArrayList<>();
            List<ClassEntity> purchasedClasses = new ArrayList<>();

            for (OrderItem item : orderItems) {
                Reservation reservation = new Reservation();
                reservation.setUser(lockedOrder.getUser());
                reservation.setClazz(item.getClazz());
                reservation.setSchedule(item.getSchedule());
                reservation.setOrderItem(item);
                reservation.setStatus(ReservationStatus.RESERVED);
                reservationsToSave.add(reservation);

                purchasedClasses.add(item.getClazz());

                if (item.getSchedule() != null) {
                    ClassSchedule schedule = lockedSchedules.getOrDefault(
                            item.getSchedule().getScheduleId(), item.getSchedule());
                    int currentReserved = schedule.getReservedCount() != null ? schedule.getReservedCount() : 0;
                    int updatedReserved = currentReserved + item.getQuantity();
                    schedule.setReservedCount(updatedReserved);
                    if (updatedReserved >= schedule.getCapacity()) {
                        schedule.setStatus(ScheduleStatus.FULL);
                    }
                    classScheduleRepository.save(schedule);
                }
            }
            reservationRepository.saveAll(reservationsToSave);

            // 4. 결제 완료된 클래스를 장바구니에서 자동 제거
            if (!purchasedClasses.isEmpty()) {
                cartItemRepository.deleteByUserAndClazzIn(lockedOrder.getUser(), purchasedClasses);
            }

            String orderName = buildOrderName(orderItems);

            return ConfirmResponse.builder()
                    .orderNo(lockedOrder.getOrderNo())
                    .orderName(orderName)
                    .amount(lockedOrder.getFinalAmount())
                    .status("COMPLETED")
                    .paymentMethod(formatPaymentMethod(tossResponse))
                    .reservationStatus("예약 확정")
                    .receiptUrl(lockedPayment.getReceiptUrl())
                    .approvedAt(approvedAt.toString())
                    .build();
        });
    }

    // 결제 상태 재확인 API
    public ConfirmResponse checkOrderStatus(String orderNo) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new ResourceNotFoundException("해당 주문을 찾을 수 없습니다: " + orderNo));

        if (!order.getUser().getEmail().equals(email)) {
            throw new InvalidStateException("본인의 주문만 조회할 수 있습니다.");
        }

        Payment payment = paymentRepository.findByOrder(order)
                .orElseThrow(() -> new InvalidStateException("결제 정보를 찾을 수 없습니다."));

        // Fast-Path (이미 확정된 경우)
        if (order.getStatus() == OrderStatus.PAID && payment.getStatus() == PaymentStatus.DONE) {
            List<OrderItem> orderItems = orderItemRepository.findByOrder(order);
            return buildCompletedResponseFromDb(order, payment, orderItems);
        }

        // 예약 확정 실패 후 미완료 취소만 재시도한다.
        if ("RESERVATION_FAILED".equals(payment.getFailReason()) || "AUTO_CANCEL_RETRY_NEEDED".equals(payment.getFailReason())) {
            if ("AUTO_CANCEL_RETRY_NEEDED".equals(payment.getFailReason())) {
                retryPendingAutoCancel(payment);
            }
            return buildReservationFailedResponse(order, payment, "예약을 확정하지 못했습니다.");
        }

        if (order.getStatus() == OrderStatus.EXPIRED) {
            return ConfirmResponse.builder()
                    .orderNo(order.getOrderNo())
                    .amount(order.getFinalAmount())
                    .status("EXPIRED")
                    .errorCode("ORDER_EXPIRED")
                    .errorMessage("결제 유효시간이 만료된 주문입니다.")
                    .build();
        }

        if (order.getStatus() == OrderStatus.FAILED) {
            return ConfirmResponse.builder()
                    .orderNo(order.getOrderNo())
                    .amount(order.getFinalAmount())
                    .status("PAYMENT_FAILED")
                    .errorMessage(payment.getFailReason())
                    .build();
        }

        // 미확정(IN_PROGRESS / READY)인 경우 토스 단건 조회
        TossApproveResponse checkResponse = fetchTossPaymentSingle(orderNo);
        if (checkResponse != null) {
            if ("DONE".equalsIgnoreCase(checkResponse.getStatus())) {
                return completeReservationInTx(order, payment, checkResponse.getPaymentKey(), checkResponse);
            } else if ("ABORTED".equalsIgnoreCase(checkResponse.getStatus()) || "EXPIRED".equalsIgnoreCase(checkResponse.getStatus())) {
                handleOrderExpired(order, payment);
                return ConfirmResponse.builder()
                        .orderNo(order.getOrderNo())
                        .amount(order.getFinalAmount())
                        .status("EXPIRED")
                        .errorCode("ORDER_EXPIRED")
                        .build();
            }
        }

        return ConfirmResponse.builder()
                .orderNo(order.getOrderNo())
                .amount(order.getFinalAmount())
                .status("PROCESSING")
                .paymentStatus("처리 중")
                .message("결제 처리 중입니다. 잠시 후 다시 확인해 주세요.")
                .build();
    }

    // =========================================================================
    // [스케줄러 전용] IN_PROGRESS 상태인 주문을 토스 단건 조회를 통해 자동 확정
    // =========================================================================
    public void syncInProgressPayment(Payment payment) {
        Order order = payment.getOrder();
        if (order == null || payment.getStatus() != PaymentStatus.IN_PROGRESS) {
            return;
        }

        String orderNo = order.getOrderNo();
        log.info("[PaymentScheduler] IN_PROGRESS 주문 토스 단건 조회 자동 동기화 시도: orderNo={}", orderNo);

        TossApproveResponse checkResponse = fetchTossPaymentSingle(orderNo);
        if (checkResponse == null) {
            log.warn("[PaymentScheduler] 토스 단건 조회 응답 없음(처리 중 또는 네트워크 지연): orderNo={}", orderNo);
            return;
        }

        String tossStatus = checkResponse.getStatus();

        if ("DONE".equalsIgnoreCase(tossStatus)) {
            log.info("[PaymentScheduler] 토스 승인 완료 확인 -> 예약 확정 진행: orderNo={}", orderNo);
            completeReservationInTx(order, payment, checkResponse.getPaymentKey(), checkResponse);
        } else if ("ABORTED".equalsIgnoreCase(tossStatus) || "EXPIRED".equalsIgnoreCase(tossStatus)) {
            log.info("[PaymentScheduler] 토스 실패/만료 확인 -> 주문 정리: orderNo={}, tossStatus={}", orderNo, tossStatus);
            handleOrderExpired(order, payment);
        }
    }

    // =========================================================================
    // [스케줄러 및 재확인 전용] 정원 초과 자동 환불이 DONE이 안 된 건(AUTO_CANCEL_RETRY_NEEDED) 재호출
    // =========================================================================
    public void retryPendingAutoCancel(Payment payment) {
        if (payment == null || !"AUTO_CANCEL_RETRY_NEEDED".equals(payment.getFailReason())) {
            return;
        }
        String paymentKey = payment.getPaymentKey();
        if (paymentKey == null || paymentKey.isBlank()) {
            return;
        }

        log.info("[PaymentAutoCancelRetry] 미완료 자동 환불 재호출 시도: paymentKey={}", paymentKey);
        boolean isCancelDone = tryAutoCancelTossPayment(
                paymentKey, "정원 초과로 인한 예약 확정 실패 자동 환불", 1
        );

        if (isCancelDone) {
            runInNewTransaction(() -> {
                payment.setStatus(PaymentStatus.CANCELED);
                payment.setFailReason("RESERVATION_FAILED");
                paymentRepository.save(payment);
            });
            log.info("[PaymentAutoCancelRetry] 자동 환불 최종 완료(DONE): paymentKey={}", paymentKey);
        }
    }

    // =========================================================================
    // 5. [POST /payment/refund_order] 정책 기반 결제 취소/환불 API (전체 취소 & 특정 강의 선택 부분 취소 지원)
    // =========================================================================
    public RefundResponse refundOrder(RefundRequest request) {
        return refundOrderInternal(request, false);
    }

    // 관리자 판매 중지와 강사 회차 취소는 해당 상품을 위약금 없이 환불한다.
    // 기존 취소 엔진의 토스 멱등키, 예약·정원·결제 상태 반영을 그대로 사용한다.
    public RefundResponse refundCanceledSchedule(OrderItem item, String reason) {
        RefundRequest request = new RefundRequest(item.getOrder().getOrderNo(), reason);
        request.setOrder_item_id(item.getOrderItemId());
        return refundOrderInternal(request, true);
    }

    private record RefundPreparation(
            String orderNo,
            String paymentKey,
            OrderStatus prevOrderStatus,
            PaymentStatus prevPaymentStatus,
            List<Integer> refundedItemIds,
            Map<Integer, Integer> itemRefundRateMap,
            int totalRefundAmount,
            int minRefundRate,
            String reason,
            String idempotencySuffix
    ) {
    }

    private RefundResponse refundOrderInternal(RefundRequest request, boolean adminForced) {
        String email = adminForced ? null : SecurityContextHolder.getContext().getAuthentication().getName();
        String reason = (request.getReason() != null && !request.getReason().isBlank())
                ? request.getReason()
                : "고객 요청에 의한 결제 취소";

        // [TX 1] 주문 및 예약 행 비관적 락 → 정책 검증 → REFUND_IN_PROGRESS 선점 커밋 후 락 해제
        RefundPreparation prep = executeInNewTransaction(() -> {
            Order order = orderRepository.findByOrderNoWithLock(request.getOrder_no())
                    .orElseThrow(() -> new ResourceNotFoundException("해당 주문을 찾을 수 없습니다: " + request.getOrder_no()));

            if (!adminForced && !order.getUser().getEmail().equals(email)) {
                throw new InvalidStateException("본인의 주문만 환불할 수 있습니다.");
            }

            if (order.getStatus() == OrderStatus.REFUND_IN_PROGRESS) {
                throw new InvalidStateException("이미 환불 처리 중인 주문입니다.");
            }

            // 1차 부분 취소(PARTIAL_REFUNDED) 후 남은 강의를 추가 취소하는 경우도 허용
            if (order.getStatus() != OrderStatus.PAID && order.getStatus() != OrderStatus.PARTIAL_REFUNDED) {
                throw new InvalidStateException("결제 완료(PAID) 또는 부분 환불(PARTIAL_REFUNDED) 상태의 주문만 환불할 수 있습니다.");
            }

            Payment payment = paymentRepository.findByOrder(order)
                    .orElseThrow(() -> new InvalidStateException("결제 정보를 찾을 수 없습니다."));

            if (payment.getStatus() == PaymentStatus.REFUND_IN_PROGRESS) {
                throw new InvalidStateException("이미 환불 처리 중인 결제입니다.");
            }

            if (payment.getStatus() != PaymentStatus.DONE && payment.getStatus() != PaymentStatus.PARTIAL_CANCELED) {
                throw new InvalidStateException("완료된 결제만 환불할 수 있습니다.");
            }

            List<OrderItem> allOrderItems = orderItemRepository.findByOrder(order);
            if (allOrderItems.isEmpty()) {
                throw new InvalidStateException("주문 상품 내역이 존재하지 않습니다.");
            }

            Set<Integer> requestedItemIds = new LinkedHashSet<>();
            if (request.getOrder_item_id() != null) {
                requestedItemIds.add(request.getOrder_item_id());
            }
            if (request.getOrder_item_ids() != null && !request.getOrder_item_ids().isEmpty()) {
                requestedItemIds.addAll(request.getOrder_item_ids());
            }

            List<OrderItem> targetItemsToRefund = new ArrayList<>();
            if (!requestedItemIds.isEmpty()) {
                Map<Integer, OrderItem> itemByIdMap = new HashMap<>();
                for (OrderItem item : allOrderItems) {
                    itemByIdMap.put(item.getOrderItemId(), item);
                }
                for (Integer reqItemId : requestedItemIds) {
                    OrderItem matched = itemByIdMap.get(reqItemId);
                    if (matched == null) {
                        throw new InvalidStateException("해당 주문에 포함되지 않은 주문 상품 ID입니다: " + reqItemId);
                    }
                    if (matched.getStatus() != OrderItemStatus.PAID) {
                        throw new InvalidStateException("이미 환불되었거나 취소 불가능한 강의입니다: " + matched.getClassTitle());
                    }
                    targetItemsToRefund.add(matched);
                }
            } else {
                for (OrderItem item : allOrderItems) {
                    if (item.getStatus() == OrderItemStatus.PAID) {
                        targetItemsToRefund.add(item);
                    }
                }
                if (targetItemsToRefund.isEmpty()) {
                    throw new InvalidStateException("환불 가능한 결제 완료 상태의 강의가 없습니다.");
                }
            }

            int totalRefundAmount = 0;
            int minRefundRate = 100;
            Map<Integer, Integer> itemRefundRateMap = new HashMap<>();
            List<Integer> refundedItemIds = new ArrayList<>();

            for (OrderItem item : targetItemsToRefund) {
                Reservation reservation = reservationRepository.findByOrderItem(item)
                        .flatMap(r -> reservationRepository.findByIdWithLock(r.getReservationId()))
                        .orElse(null);
                RefundPolicyResult policy = adminForced
                        ? new RefundPolicyResult(true, 100, request.getReason())
                        : evaluateRefundPolicy(item, payment, reservation);
                if (!policy.refundable()) {
                    throw new InvalidStateException(policy.reason());
                }

                int rate = policy.refundRate();
                int itemRefundAmount = (int) Math.round(item.getFinalItemPrice() * (rate / 100.0));
                totalRefundAmount += itemRefundAmount;
                if (rate < minRefundRate) {
                    minRefundRate = rate;
                }
                itemRefundRateMap.put(item.getOrderItemId(), rate);
                refundedItemIds.add(item.getOrderItemId());
            }

            OrderStatus prevOrderStatus = order.getStatus();
            PaymentStatus prevPaymentStatus = payment.getStatus();
            order.setStatus(OrderStatus.REFUND_IN_PROGRESS);
            payment.setStatus(PaymentStatus.REFUND_IN_PROGRESS);
            orderRepository.save(order);
            paymentRepository.save(payment);

            String idempotencySuffix = refundedItemIds.stream()
                    .sorted()
                    .map(String::valueOf)
                    .reduce((a, b) -> a + "-" + b)
                    .orElse("ALL");

            return new RefundPreparation(
                    order.getOrderNo(),
                    payment.getPaymentKey(),
                    prevOrderStatus,
                    prevPaymentStatus,
                    refundedItemIds,
                    itemRefundRateMap,
                    totalRefundAmount,
                    minRefundRate,
                    reason,
                    idempotencySuffix
            );
        });

        // [외부 HTTP] DB 락을 푼 상태에서 토스 취소 API 호출
        TossCancelResponse tossCancelResponse = null;
        try {
            if (prep.totalRefundAmount() > 0) {
                tossCancelResponse = cancelTossPaymentWithKey(
                        prep.paymentKey(), prep.reason(), prep.totalRefundAmount(), prep.idempotencySuffix()
                );
            }

            // [공식 가이드 검증] cancels.cancelStatus == "DONE" 여부 확인
            String tossCancelStatus = "DONE";
            String canceledAt = LocalDateTime.now().toString();
            if (tossCancelResponse != null && tossCancelResponse.getCancels() != null && !tossCancelResponse.getCancels().isEmpty()) {
                TossCancelResponse.TossCancelDetail latestCancel =
                        tossCancelResponse.getCancels().get(tossCancelResponse.getCancels().size() - 1);
                if (latestCancel.getCancelStatus() != null) {
                    tossCancelStatus = latestCancel.getCancelStatus();
                    if (!"DONE".equalsIgnoreCase(tossCancelStatus)) {
                        throw new InvalidStateException("토스 결제 취소가 완료(DONE)되지 않았습니다. 상태: " + tossCancelStatus);
                    }
                }
                if (latestCancel.getCanceledAt() != null) {
                    try {
                        canceledAt = OffsetDateTime.parse(latestCancel.getCanceledAt()).toLocalDateTime().toString();
                    } catch (Exception e) {
                        canceledAt = latestCancel.getCanceledAt();
                    }
                }
            }

            final TossCancelResponse finalTossCancelResponse = tossCancelResponse;
            final String finalTossCancelStatus = tossCancelStatus;
            final String finalCanceledAt = canceledAt;

            // [TX 2] 최종 환불 완료 반영
            return executeInNewTransaction(() -> {
                Order lockedOrder = orderRepository.findByOrderNoWithLock(prep.orderNo())
                        .orElseThrow(() -> new ResourceNotFoundException("해당 주문을 찾을 수 없습니다: " + prep.orderNo()));
                Payment lockedPayment = paymentRepository.findByOrder(lockedOrder)
                        .orElseThrow(() -> new InvalidStateException("결제 정보를 찾을 수 없습니다."));

                List<OrderItem> allOrderItems = orderItemRepository.findByOrder(lockedOrder);
                Map<Integer, OrderItem> itemMap = new HashMap<>();
                for (OrderItem oi : allOrderItems) {
                    itemMap.put(oi.getOrderItemId(), oi);
                }
                List<OrderItem> targetItemsToRefund = new ArrayList<>();
                for (Integer itemId : prep.refundedItemIds()) {
                    OrderItem oi = itemMap.get(itemId);
                    if (oi != null) {
                        targetItemsToRefund.add(oi);
                    }
                }

                // 새 Refund 이력 저장 전에 과거 누적 환불 내역 합계를 먼저 조회 (JPA Auto-Flush로 인한 이중 합산 방지)
                int previousRefundAmount = refundRepository.findByOrderItemIn(allOrderItems).stream()
                        .mapToInt(Refund::getRefundAmount)
                        .sum();

                for (OrderItem item : targetItemsToRefund) {
                    item.setStatus(OrderItemStatus.REFUNDED);
                    orderItemRepository.save(item);

                    Reservation reservation = reservationRepository.findByOrderItem(item).orElse(null);
                    if (reservation != null) {
                        reservation.setStatus(ReservationStatus.CANCELED);
                        reservationRepository.save(reservation);
                    }

                    if (item.getSchedule() != null) {
                        classScheduleRepository.releaseSeats(item.getSchedule().getScheduleId(), item.getQuantity());
                    }

                    int rate = prep.itemRefundRateMap().getOrDefault(item.getOrderItemId(), 100);
                    int refundAmount = (int) Math.round(item.getFinalItemPrice() * (rate / 100.0));

                    Refund refund = new Refund();
                    refund.setOrderItem(item);
                    refund.setUser(lockedOrder.getUser());
                    refund.setReason(prep.reason());
                    refund.setRefundRate(rate);
                    refund.setRefundAmount(refundAmount);
                    refund.setStatus(RefundStatus.COMPLETED);
                    refund.setProcessedAt(LocalDateTime.now());
                    refundRepository.save(refund);
                }

                boolean hasRemainingPaidItems = allOrderItems.stream()
                        .anyMatch(oi -> oi.getStatus() == OrderItemStatus.PAID);
                int accumulatedRefundAmount = previousRefundAmount + prep.totalRefundAmount();
                boolean isAllOrderItemsRefunded = !hasRemainingPaidItems;
                boolean isFullPaymentAmountCanceled = isAllOrderItemsRefunded && (accumulatedRefundAmount >= lockedPayment.getAmount());

                lockedOrder.setStatus(isAllOrderItemsRefunded ? OrderStatus.REFUNDED : OrderStatus.PARTIAL_REFUNDED);
                lockedPayment.setStatus(isFullPaymentAmountCanceled ? PaymentStatus.CANCELED : PaymentStatus.PARTIAL_CANCELED);
                orderRepository.save(lockedOrder);
                paymentRepository.save(lockedPayment);

                return RefundResponse.builder()
                        .orderNo(lockedOrder.getOrderNo())
                        .orderName(buildOrderName(targetItemsToRefund))
                        .refundedOrderItemIds(prep.refundedItemIds())
                        .refundAmount(prep.totalRefundAmount())
                        .refundRate(prep.minRefundRate())
                        .refundMethod(formatRefundMethod(finalTossCancelResponse, lockedPayment))
                        .status(isAllOrderItemsRefunded ? "REFUNDED" : "PARTIAL_REFUNDED")
                        .cancelStatus(finalTossCancelStatus)
                        .canceledAt(finalCanceledAt)
                        .message("환불이 정상적으로 완료되었습니다.")
                        .build();
            });
        } catch (RuntimeException e) {
            // 토스 취소 호출 실패 시 REFUND_IN_PROGRESS 상태를 직전 상태로 복구
            runInNewTransaction(() -> {
                Order lockedOrder = orderRepository.findByOrderNoWithLock(prep.orderNo()).orElse(null);
                if (lockedOrder != null && lockedOrder.getStatus() == OrderStatus.REFUND_IN_PROGRESS) {
                    lockedOrder.setStatus(prep.prevOrderStatus());
                    orderRepository.save(lockedOrder);
                }
                if (lockedOrder != null) {
                    Payment lockedPayment = paymentRepository.findByOrder(lockedOrder).orElse(null);
                    if (lockedPayment != null && lockedPayment.getStatus() == PaymentStatus.REFUND_IN_PROGRESS) {
                        lockedPayment.setStatus(prep.prevPaymentStatus());
                        paymentRepository.save(lockedPayment);
                    }
                }
            });
            throw e;
        }
    }

    // 대기 중 임시 주문 취소 API (멱등성 보장)
    @Transactional
    public void cancelPendingOrder(CancelPendingRequest request) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();

        Optional<Order> optOrder = orderRepository.findByOrderNoWithLock(request.getOrder_no());
        if (optOrder.isEmpty()) {
            return; // 이미 만료/삭제된 건은 멱등하게 200 처리
        }

        Order order = optOrder.get();
        if (!order.getUser().getEmail().equals(email)) {
            throw new InvalidStateException("본인의 주문만 취소할 수 있습니다.");
        }

        if (order.getStatus() != OrderStatus.PENDING) {
            return; // 이미 결제완료/만료된 건은 무시
        }

        Payment payment = paymentRepository.findByOrder(order).orElse(null);
        if (payment != null && payment.getStatus() != PaymentStatus.READY) {
            throw new InvalidStateException("진행 중인 결제는 취소할 수 없습니다.");
        }

        // 대기 주문, 주문 상품, 결제 상태를 각각 CANCELED / ABORTED로 일괄 변경
        order.setStatus(OrderStatus.CANCELED);
        orderRepository.save(order);

        List<OrderItem> items = orderItemRepository.findByOrder(order);
        for (OrderItem item : items) {
            item.setStatus(OrderItemStatus.CANCELED);
        }
        orderItemRepository.saveAll(items);

        if (payment != null) {
            payment.setStatus(PaymentStatus.ABORTED);
            payment.setFailReason("USER_CANCELED");
            paymentRepository.save(payment);
        }
    }

    // 토스 취소 API 호출 (자동 취소 등 전액 취소)
    public TossCancelResponse cancelTossPayment(String paymentKey, String cancelReason, Integer cancelAmount) {
        return cancelTossPaymentWithKey(paymentKey, cancelReason, cancelAmount, "AUTO-FULL");
    }

    // 품목 ID 기반 고정 멱등키 및 33개 토스 취소 에러 코드 대응 취소 엔진
    public TossCancelResponse cancelTossPaymentWithKey(String paymentKey, String cancelReason, Integer cancelAmount, String itemKeySuffix) {
        String authValue = Base64.getEncoder().encodeToString((tossSecretKey + ":").getBytes(StandardCharsets.UTF_8));
        RestClient restClient = createTimeoutRestClient();

        Map<String, Object> body = new HashMap<>();
        body.put("cancelReason", cancelReason);
        if (cancelAmount != null) {
            body.put("cancelAmount", cancelAmount);
        }

        String idempotencyKey = "CANCEL-" + paymentKey
                + (itemKeySuffix != null && !itemKeySuffix.isEmpty() ? "-ITEMS-" + itemKeySuffix : "")
                + "-" + (cancelAmount != null ? cancelAmount : "ALL");

        try {
            return restClient.post()
                    .uri("https://api.tosspayments.com/v1/payments/" + paymentKey + "/cancel")
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + authValue)
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(TossCancelResponse.class);
        } catch (HttpStatusCodeException e) {
            String responseBody = e.getResponseBodyAsString();
            String errCode = "UNKNOWN_ERROR";
            String errMsg = e.getMessage();
            try {
                TossApproveResponse errResp = objectMapper.readValue(responseBody, TossApproveResponse.class);
                if (errResp.getFailure() != null) {
                    errCode = errResp.getFailure().getCode();
                    errMsg = errResp.getFailure().getMessage();
                }
            } catch (Exception ignored) {}

            log.warn("[TossCancel] 토스 취소 API 에러 응답: code={}, msg={}", errCode, errMsg);

            // Group 1: 이미 취소됨 (ALREADY_CANCELED_PAYMENT, ALREADY_REFUND_PAYMENT)
            if ("ALREADY_CANCELED_PAYMENT".equalsIgnoreCase(errCode) || "ALREADY_REFUND_PAYMENT".equalsIgnoreCase(errCode)) {
                log.info("[TossCancel] 이미 취소된 건입니다. 단건 조회로 최신 상태 동기화: paymentKey={}", paymentKey);
                TossApproveResponse single = fetchTossPaymentByPaymentKey(paymentKey);
                if (single != null) {
                    return convertToCancelResponse(single);
                }
            }

            // Group 3: 취소 가능 잔액 불일치 (이미 취소 처리되어 차감되었는지 단건 조회로 확인)
            if ("NOT_MATCHES_REFUNDABLE_AMOUNT".equalsIgnoreCase(errCode) || "NOT_CANCELABLE_AMOUNT".equalsIgnoreCase(errCode)) {
                log.info("[TossCancel] 잔액 불일치 에러({}). 단건 조회로 취소 반영 여부 확인: paymentKey={}", errCode, paymentKey);
                TossApproveResponse single = fetchTossPaymentByPaymentKey(paymentKey);
                if (single != null && isCancelReflected(single, cancelAmount, cancelReason)) {
                    log.info("[TossCancel] 이미 토스에 정상 반영됨을 확인: paymentKey={}", paymentKey);
                    return convertToCancelResponse(single);
                }
                throw new InvalidStateException("취소 가능 잔액이 일치하지 않습니다: " + errMsg);
            }

            // Group 2: 일시적 장애 / 동시 요청 제한 / 은행 점검 / 500 에러 (10종)
            if (isTemporaryCancelError(errCode)) {
                log.warn("[TossCancel] 일시적 장애/동시요청 에러({}). 단건 조회로 기반영 여부 확인: paymentKey={}", errCode, paymentKey);
                TossApproveResponse single = fetchTossPaymentByPaymentKey(paymentKey);
                if (single != null && isCancelReflected(single, cancelAmount, cancelReason)) {
                    log.info("[TossCancel] 기반영 확인되어 성공 처리: paymentKey={}", paymentKey);
                    return convertToCancelResponse(single);
                }
                throw new InvalidStateException("결제 취소 처리 중 일시적인 오류가 발생했습니다(" + errCode + "). 잠시 후 다시 확인해 주세요.");
            }

            // Group 4: 복구 불가능한 영구적 4xx 에러 (19종)
            throw new InvalidStateException(mapFatalCancelErrorMessage(errCode, errMsg));
        } catch (ResourceAccessException e) {
            log.warn("[TossCancel] 통신 타임아웃 발생. 단건 조회로 기반영 여부 확인: paymentKey={}", paymentKey);
            TossApproveResponse single = fetchTossPaymentByPaymentKey(paymentKey);
            if (single != null && isCancelReflected(single, cancelAmount, cancelReason)) {
                log.info("[TossCancel] 타임아웃 후 단건 조회 결과 기반영 확인: paymentKey={}", paymentKey);
                return convertToCancelResponse(single);
            }
            throw new InvalidStateException("토스 결제 취소 통신 중 타임아웃이 발생했습니다. 결제 상태 확인이 필요합니다.");
        } catch (Exception e) {
            log.error("[TossCancel] 토스 결제 취소 API 알 수 없는 실패: paymentKey={}, error={}", paymentKey, e.getMessage());
            throw new InvalidStateException("토스 결제 취소 실패: " + e.getMessage());
        }
    }

    /**
     * paymentKey를 기준으로 토스페이먼츠 단건 결제 조회 API 호출
     * (결제 취소 API 에러 및 타임아웃 발생 시 실제 취소 반영 여부 확인용)
     */
    public TossApproveResponse fetchTossPaymentByPaymentKey(String paymentKey) {
        String authValue = Base64.getEncoder().encodeToString((tossSecretKey + ":").getBytes(StandardCharsets.UTF_8));
        RestClient restClient = createTimeoutRestClient();

        try {
            return restClient.get()
                    .uri("https://api.tosspayments.com/v1/payments/" + paymentKey)
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + authValue)
                    .retrieve()
                    .body(TossApproveResponse.class);
        } catch (Exception e) {
            log.warn("[TossSingleInquiry] paymentKey 단건 조회 실패: paymentKey={}, msg={}", paymentKey, e.getMessage());
            return null;
        }
    }

    /**
     * 토스 취소 API 에러 코드가 일시적 장애/연속 요청 제한/네트워크 지연(Group 2)에 해당하는지 판별
     */
    private boolean isTemporaryCancelError(String errCode) {
        if (errCode == null) return false;
        return switch (errCode.toUpperCase()) {
            case "FORBIDDEN_CONSECUTIVE_REQUEST",
                 "PROVIDER_ERROR",
                 "NOT_AVAILABLE_BANK",
                 "FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING",
                 "FAILED_INTERNAL_SYSTEM_PROCESSING",
                 "UNKNOWN_PAYMENT_ERROR",
                 "UNKNOWN_STATUS",
                 "INTERNAL_SERVER_ERROR",
                 "GATEWAY_TIMEOUT",
                 "SERVICE_UNAVAILABLE" -> true;
            default -> false;
        };
    }

    /**
     * 토스 취소 API의 복구 불가능한 4xx 에러 코드(Group 4)를 사용자 친화적인 안내 메시지로 변환
     */
    private String mapFatalCancelErrorMessage(String code, String defaultMsg) {
        if (code == null) return "결제 취소 실패: " + defaultMsg;
        return switch (code.toUpperCase()) {
            case "NOT_CANCELABLE_PAYMENT" -> "취소할 수 없는 결제 건입니다.";
            case "REFUND_NOT_POSSIBLE" -> "환불이 불가능한 결제입니다.";
            case "EXCEED_MAX_REFUND_DUE" -> "환불 가능 기한이 초과되었습니다.";
            case "NOT_FOUND_PAYMENT" -> "존재하지 않는 결제 정보입니다.";
            case "INVALID_REFUND_ACCOUNT_INFO", "INVALID_REFUND_ACCOUNT_NUMBER", "INVALID_ACCOUNT_INFO_RE_TRY" -> "환불 계좌 정보가 올바르지 않습니다.";
            case "NOT_ALLOWED_POINT_USE" -> "포인트 사용 결제 취소가 허용되지 않는 상태입니다.";
            case "EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT", "NOT_CANCELABLE_PAYMENT_FOR_DISCOUNT" -> "할인 적용 결제 취소 금액 한도를 초과했습니다.";
            case "UNAPPROVED_ORDER_ID" -> "승인되지 않은 주문입니다.";
            case "UNAUTHORIZED_KEY" -> "토스페이먼츠 인증 키가 올바르지 않습니다.";
            default -> "결제 취소 처리 중 오류가 발생했습니다: " + defaultMsg;
        };
    }

    /**
     * 토스 단건 조회 결과를 바탕으로 요청했던 취소 건이 이미 토스 측에 정상 반영되었는지 검증
     */
    private boolean isCancelReflected(TossApproveResponse single, Integer cancelAmount, String cancelReason) {
        if (single == null) return false;
        // 1. 전체 잔여 금액이 0이면 이미 취소 완료된 상태
        if (single.getBalanceAmount() != null && single.getBalanceAmount() == 0) {
            return true;
        }
        // 2. status가 CANCELED 인 경우
        if ("CANCELED".equalsIgnoreCase(single.getStatus())) {
            return true;
        }
        // 3. cancels 내역에 해당 cancelReason 또는 최근 취소 금액이 존재하는지 확인
        if (single.getCancels() != null && !single.getCancels().isEmpty()) {
            for (TossCancelResponse.TossCancelDetail detail : single.getCancels()) {
                if (cancelReason != null && cancelReason.equals(detail.getCancelReason())) {
                    return true;
                }
                if (cancelAmount != null && cancelAmount.equals(detail.getCancelAmount())) {
                    return true;
                }
            }
        }
        // 4. 부분 환불 등 cancels 상세가 비어있는 경우 누적 취소 금액(totalAmount - balanceAmount) 기준으로 확인
        if (single.getTotalAmount() != null && single.getBalanceAmount() != null && cancelAmount != null) {
            int canceledTotal = single.getTotalAmount() - single.getBalanceAmount();
            if (canceledTotal >= cancelAmount) {
                return true;
            }
        }
        return false;
    }

    /**
     * 단건 결제 조회 응답(TossApproveResponse)을 취소 응답 객체(TossCancelResponse) 형태로 변환
     */
    private TossCancelResponse convertToCancelResponse(TossApproveResponse single) {
        TossCancelResponse resp = new TossCancelResponse();
        resp.setPaymentKey(single.getPaymentKey());
        resp.setOrderId(single.getOrderId());
        resp.setStatus(single.getStatus());
        resp.setMethod(single.getMethod());
        resp.setCard(single.getCard());
        resp.setEasyPay(single.getEasyPay());
        resp.setCancels(single.getCancels());
        return resp;
    }

    /**
     * 강의 유형별 취소·환불 가능 여부 및 환불율(100% / 50% / 0%) 판별
     * (실제 환불 실행과 사전 조회의 정책 불일치를 막기 위해 단일 메서드로 통합)
     */
    public RefundPolicyResult evaluateRefundPolicy(OrderItem item, Payment payment, Reservation reservation) {
        if (item.getClazz().getClassType() == ClassType.OFFLINE) {
            ClassSchedule schedule = item.getSchedule();
            if (schedule == null) {
                return new RefundPolicyResult(false, 0, "오프라인 강의 일정이 존재하지 않습니다.");
            }
            LocalDate today = LocalDate.now(KST);
            LocalDate classDate = schedule.getStartAt().toLocalDate();
            long daysBetween = ChronoUnit.DAYS.between(today, classDate);

            if (daysBetween <= 0) {
                return new RefundPolicyResult(false, 0, "수업 당일 또는 이미 시작된 오프라인 강의는 취소/환불이 불가합니다.");
            } else if (daysBetween <= 2) {
                return new RefundPolicyResult(true, 50, null);
            } else {
                return new RefundPolicyResult(true, 100, null);
            }
        }

        // 온라인 강의: KST 날짜 기준 결제일로부터 10일 이내 & 강의 미시청 시 100% 환불
        LocalDateTime baseTime = payment.getApprovedAt() != null
                ? payment.getApprovedAt()
                : item.getOrder().getOrderedAt();
        if (baseTime != null) {
            long daysSinceApproved = ChronoUnit.DAYS.between(baseTime.toLocalDate(), LocalDate.now(KST));
            if (daysSinceApproved > 10) {
                return new RefundPolicyResult(false, 0, "결제 후 10일이 경과하여 환불이 불가합니다.");
            }
        }
        if (reservation != null && reservation.getFirstWatchedAt() != null) {
            return new RefundPolicyResult(false, 0, "이미 수강을 시작한 강의는 환불이 불가합니다.");
        }
        return new RefundPolicyResult(true, 100, null);
    }

    /**
     * 주문 번호(orderNo)를 기준으로 토스페이먼츠 단건 결제 조회 API 호출
     * (결제 승인 타임아웃, 상태 재확인, 상세 결제 내역 조회 및 스케줄러 IN_PROGRESS 동기화 시 사용)
     */
    public TossApproveResponse fetchTossPaymentSingle(String orderNo) {
        String authValue = Base64.getEncoder().encodeToString((tossSecretKey + ":").getBytes(StandardCharsets.UTF_8));
        RestClient restClient = createTimeoutRestClient();

        try {
            return restClient.get()
                    .uri("https://api.tosspayments.com/v1/payments/orders/" + orderNo)
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + authValue)
                    .retrieve()
                    .body(TossApproveResponse.class);
        } catch (Exception e) {
            log.warn("[TossSingleInquiry] 단건 조회 실패: orderNo={}, msg={}", orderNo, e.getMessage());
            return null;
        }
    }

    /**
     * 10분 유효시간 만료 시 독립 트랜잭션으로 주문(EXPIRED), 주문상품(EXPIRED), 결제(ABORTED) 상태 정리
     */
    private void handleOrderExpired(Order order, Payment payment) {
        runInNewTransaction(() -> {
            Order lockedOrder = orderRepository.findByOrderNoWithLock(order.getOrderNo()).orElse(null);
            if (lockedOrder == null || lockedOrder.getStatus() != OrderStatus.PENDING) {
                return;
            }
            Payment lockedPayment = paymentRepository.findByOrder(lockedOrder).orElse(null);
            if (lockedPayment != null
                    && lockedPayment.getStatus() != PaymentStatus.READY
                    && lockedPayment.getStatus() != PaymentStatus.IN_PROGRESS) {
                return;
            }

            lockedOrder.setStatus(OrderStatus.EXPIRED);
            orderRepository.save(lockedOrder);

            List<OrderItem> items = orderItemRepository.findByOrder(lockedOrder);
            for (OrderItem item : items) {
                item.setStatus(OrderItemStatus.EXPIRED);
            }
            orderItemRepository.saveAll(items);

            if (lockedPayment != null) {
                lockedPayment.setStatus(PaymentStatus.ABORTED);
                lockedPayment.setFailReason("ORDER_EXPIRED");
                paymentRepository.save(lockedPayment);
            }
        });
    }

    /**
     * 토스 결제 승인 거절 시 독립 트랜잭션으로 주문(FAILED), 주문상품(FAILED), 결제(ABORTED) 및 실패 사유 저장
     */
    private void handlePaymentFailed(Order order, Payment payment, String paymentKey, String message) {
        runInNewTransaction(() -> {
            Order lockedOrder = orderRepository.findByOrderNoWithLock(order.getOrderNo()).orElse(null);
            if (lockedOrder == null || lockedOrder.getStatus() != OrderStatus.PENDING) {
                return;
            }
            Payment lockedPayment = paymentRepository.findByOrder(lockedOrder).orElse(null);
            if (lockedPayment != null
                    && lockedPayment.getStatus() != PaymentStatus.READY
                    && lockedPayment.getStatus() != PaymentStatus.IN_PROGRESS) {
                return;
            }

            lockedOrder.setStatus(OrderStatus.FAILED);
            orderRepository.save(lockedOrder);

            List<OrderItem> items = orderItemRepository.findByOrder(lockedOrder);
            for (OrderItem item : items) {
                item.setStatus(OrderItemStatus.FAILED);
            }
            orderItemRepository.saveAll(items);

            if (lockedPayment != null) {
                lockedPayment.setPaymentKey(paymentKey);
                lockedPayment.setStatus(PaymentStatus.ABORTED);
                lockedPayment.setFailReason(message != null && message.length() > 250 ? message.substring(0, 250) : message);
                paymentRepository.save(lockedPayment);
            }
        });
    }

    /**
     * 토스 승인 타임아웃 등으로 결과 불명확 시 독립 트랜잭션으로 결제 상태를 IN_PROGRESS(처리 중)로 기록
     */
    private void handlePaymentInProgress(Payment payment, String paymentKey) {
        runInNewTransaction(() -> {
            payment.setPaymentKey(paymentKey);
            payment.setStatus(PaymentStatus.IN_PROGRESS);
            paymentRepository.save(payment);
        });
    }

    /**
     * 주문 상품 목록을 바탕으로 대표 주문명 생성 (예: "Spring Boot 강의 외 2건")
     */
    public String buildOrderName(List<OrderItem> orderItems) {
        if (orderItems == null || orderItems.isEmpty()) {
            return "클래스 결제";
        }
        return (orderItems.size() > 1)
                ? orderItems.get(0).getClassTitle() + " 외 " + (orderItems.size() - 1) + "건"
                : orderItems.get(0).getClassTitle();
    }

    private ConfirmResponse buildReservationFailedResponse(Order order, Payment payment, String failureMessage) {
        boolean canceled = payment.getStatus() == PaymentStatus.CANCELED;
        String cancelMessage = canceled
                ? "결제가 취소되었습니다."
                : "결제 취소를 처리 중입니다. 잠시 후 결제 내역을 확인해 주세요.";
        return ConfirmResponse.builder()
                .orderNo(order.getOrderNo())
                .amount(order.getFinalAmount())
                .status("RESERVATION_FAILED")
                .cancelStatus(canceled ? "취소 완료" : "취소 진행 중")
                .message(failureMessage + " " + cancelMessage)
                .build();
    }

    /**
     * 이미 확정(PAID/DONE)된 주문에 대해 DB 정보를 기반으로 멱등 완료 응답 DTO 생성
     */
    private ConfirmResponse buildCompletedResponseFromDb(Order order, Payment payment, List<OrderItem> orderItems) {
        return ConfirmResponse.builder()
                .orderNo(order.getOrderNo())
                .orderName(buildOrderName(orderItems))
                .amount(order.getFinalAmount())
                .status("COMPLETED")
                .paymentMethod(payment.getMethod() != null ? payment.getMethod() : "신용카드")
                .reservationStatus("예약 확정")
                .receiptUrl(payment.getReceiptUrl())
                .approvedAt(payment.getApprovedAt() != null ? payment.getApprovedAt().toString() : null)
                .build();
    }

    /**
     * 토스 결제 승인 응답에서 결제 수단(신용카드/간편결제 등)을 가독성 있는 문자열로 포맷팅
     */
    public String formatPaymentMethod(TossApproveResponse toss) {
        if (toss == null) return "결제 완료";
        if (toss.getCard() != null) {
            String issuer = mapCardIssuerName(toss.getCard().getIssuerCode());
            String number = toss.getCard().getNumber() != null ? toss.getCard().getNumber() : "";
            return "신용카드 (" + issuer + (number.isEmpty() ? "" : " " + number) + ")";
        } else if (toss.getEasyPay() != null) {
            return "간편결제 (" + toss.getEasyPay().getProvider() + ")";
        } else if (toss.getMethod() != null) {
            return toss.getMethod();
        }
        return "신용카드";
    }

    /**
     * 토스 취소 응답 또는 DB 결제 정보를 바탕으로 환불 수단 문자열 생성
     */
    private String formatRefundMethod(TossCancelResponse tossCancel, Payment payment) {
        if (tossCancel != null) {
            if (tossCancel.getCard() != null) {
                String issuer = mapCardIssuerName(tossCancel.getCard().getIssuerCode());
                String number = tossCancel.getCard().getNumber() != null ? tossCancel.getCard().getNumber() : "";
                return "신용카드 (" + issuer + (number.isEmpty() ? "" : " " + number) + ")";
            } else if (tossCancel.getEasyPay() != null && tossCancel.getEasyPay().getProvider() != null) {
                return "간편결제 (" + tossCancel.getEasyPay().getProvider() + ")";
            } else if (tossCancel.getMethod() != null) {
                return tossCancel.getMethod();
            }
        }
        return (payment != null && payment.getMethod() != null) ? payment.getMethod() : "신용카드";
    }

    // 정원 초과 자동 환불 시 cancels.cancelStatus == "DONE"이 될 때까지 maxAttempts회 즉시 시도
    private boolean tryAutoCancelTossPayment(String paymentKey, String cancelReason, int maxAttempts) {
        int attempts = Math.max(1, maxAttempts);
        for (int i = 1; i <= attempts; i++) {
            try {
                TossCancelResponse cancelResp = cancelTossPayment(paymentKey, cancelReason, null);
                if (isTossCancelDone(cancelResp)) {
                    return true;
                }
                log.warn("[PaymentAutoCancel] 토스 취소 응답이 DONE이 아님 (시도 {}/{}): paymentKey={}", i, attempts, paymentKey);
            } catch (Exception e) {
                log.warn("[PaymentAutoCancel] 토스 자동 취소 호출 실패 (시도 {}/{}): paymentKey={}, error={}",
                        i, attempts, paymentKey, e.getMessage());
            }
        }
        return false;
    }

    /**
     * 토스 취소 API 응답의 최신 취소 내역(cancelStatus == "DONE") 또는 결제 상태가 취소 완료인지 확인
     */
    private boolean isTossCancelDone(TossCancelResponse cancelResp) {
        if (cancelResp == null) {
            return false;
        }
        if (cancelResp.getCancels() != null && !cancelResp.getCancels().isEmpty()) {
            TossCancelResponse.TossCancelDetail latest =
                    cancelResp.getCancels().get(cancelResp.getCancels().size() - 1);
            if (latest.getCancelStatus() != null) {
                return "DONE".equalsIgnoreCase(latest.getCancelStatus());
            }
        }
        return "CANCELED".equalsIgnoreCase(cancelResp.getStatus())
                || "PARTIAL_CANCELED".equalsIgnoreCase(cancelResp.getStatus());
    }

    /**
     * 토스페이먼츠 카드 발급사 코드를 한글 카드사명으로 매핑
     */
    private String mapCardIssuerName(String issuerCode) {
        if (issuerCode == null || issuerCode.isBlank()) {
            return "카드";
        }
        return switch (issuerCode.trim()) {
            case "11", "06", "CN" -> "국민";
            case "41", "SH" -> "신한";
            case "61", "HD" -> "현대";
            case "51", "SS" -> "삼성";
            case "71", "LT" -> "롯데";
            case "31", "BC" -> "비씨";
            case "21", "HN" -> "하나";
            case "91", "NH" -> "농협";
            case "33", "WR" -> "우리";
            case "15", "KK" -> "카카오뱅크";
            case "24", "TB" -> "토스뱅크";
            default -> issuerCode;
        };
    }
}

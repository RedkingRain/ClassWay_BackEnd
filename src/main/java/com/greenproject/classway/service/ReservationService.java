package com.greenproject.classway.service;

import com.greenproject.classway.dto.MyReservationResponse;
import com.greenproject.classway.entity.*;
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

@Service
@RequiredArgsConstructor
public class ReservationService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int MAX_PAGE_SIZE = 50;
    private static final List<ReservationStatus> MY_RESERVATION_STATUSES = List.of(
            ReservationStatus.RESERVED,
            ReservationStatus.COMPLETED,
            ReservationStatus.EXPIRED
    );

    private final UserRepository userRepository;
    private final ReservationRepository reservationRepository;
    private final PaymentRepository paymentRepository;
    private final LectureRepository lectureRepository;
    private final StudyPostRepository studyPostRepository;
    private final ReviewRepository reviewRepository;
    private final PaymentService paymentService;

    /**
     * 마이페이지 예약·수강 내역 목록을 상태 필터 및 페이징(기본 4건)으로 조회합니다.
     */
    @Transactional(readOnly = true)
    public Page<MyReservationResponse> getMyReservations(String statusFilter, Pageable pageable) {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));

        String normalizedFilter = normalizeFilter(statusFilter);
        Pageable safePageable = sanitizePageable(pageable);
        LocalDateTime now = LocalDateTime.now(KST);
        LocalDate today = now.toLocalDate();

        Page<Reservation> reservationPage = reservationRepository.findMyReservations(
                user.getId(), MY_RESERVATION_STATUSES, normalizedFilter, now, safePageable
        );

        List<Reservation> reservations = reservationPage.getContent();
        if (reservations.isEmpty()) {
            return Page.empty(safePageable);
        }

        Map<Integer, Payment> paymentMap = getPaymentMap(reservations);
        Map<Integer, Long> lectureCountMap = getOnlineLectureCountMap(reservations);
        Map<Integer, Long> noticeCountMap = getRecentNoticeCountMap(reservations, now.minusDays(1));
        Set<Integer> reviewedIds = getReviewedReservationIds(reservations);

        return reservationPage.map(r -> toResponse(
                r, now, today, paymentMap, lectureCountMap, noticeCountMap, reviewedIds
        ));
    }

    private MyReservationResponse toResponse(
            Reservation r,
            LocalDateTime now,
            LocalDate today,
            Map<Integer, Payment> paymentMap,
            Map<Integer, Long> lectureCountMap,
            Map<Integer, Long> noticeCountMap,
            Set<Integer> reviewedIds
    ) {
        ClassEntity clazz = r.getClazz();
        OrderItem orderItem = r.getOrderItem();
        Order order = orderItem.getOrder();
        Payment payment = paymentMap.get(order.getOrderId());

        boolean isOnline = clazz.getClassType() == ClassType.ONLINE;
        boolean isExpired = r.getStatus() == ReservationStatus.EXPIRED;

        LocalDateTime paidAt = (payment != null && payment.getApprovedAt() != null)
                ? payment.getApprovedAt()
                : order.getOrderedAt();

        String studyStatus = resolveStudyStatus(r, clazz, now);

        boolean refundable = !isExpired
                && orderItem.getStatus() == OrderItemStatus.PAID
                && payment != null
                && paymentService.evaluateRefundPolicy(orderItem, payment, r).refundable();

        boolean hasReview = reviewedIds.contains(r.getReservationId());
        LocalDate reviewAvailableDate = resolveReviewAvailableDate(clazz, r.getSchedule(), paidAt);
        boolean reviewAvailable = !hasReview
                && reviewAvailableDate != null
                && !today.isBefore(reviewAvailableDate);

        return MyReservationResponse.builder()
                .reservationId(r.getReservationId())
                .classId(clazz.getClassId())
                .orderNo(order.getOrderNo())
                .orderItemId(orderItem.getOrderItemId())
                .title(clazz.getTitle())
                .thumbnailUrl(clazz.getThumbnailUrl())
                .classType(clazz.getClassType().name())
                .studyStatus(studyStatus)
                .isExpired(isExpired)
                .refundable(refundable)
                .paidAt(paidAt)
                .startAt(!isOnline && r.getSchedule() != null ? r.getSchedule().getStartAt() : null)
                .region(!isOnline ? clazz.getRegion() : null)
                .quantity(!isOnline ? orderItem.getQuantity() : null)
                .lectureCount(isOnline ? lectureCountMap.getOrDefault(clazz.getClassId(), 0L) : null)
                .newNoticeCount(noticeCountMap.getOrDefault(clazz.getClassId(), 0L))
                .hasReview(hasReview)
                .reviewAvailable(reviewAvailable)
                .reviewAvailableDate(reviewAvailableDate)
                .build();
    }

    private String resolveStudyStatus(Reservation r, ClassEntity clazz, LocalDateTime now) {
        if (clazz.getClassType() == ClassType.ONLINE) {
            if (r.getStatus() == ReservationStatus.EXPIRED) {
                return "COMPLETED";
            }
            return r.getFirstWatchedAt() != null ? "RUNNING" : "POSSIBLE";
        }
        ClassSchedule schedule = r.getSchedule();
        return (schedule != null && now.isBefore(schedule.getStartAt())) ? "READY" : "COMPLETED";
    }

    private LocalDate resolveReviewAvailableDate(ClassEntity clazz, ClassSchedule schedule, LocalDateTime paidAt) {
        if (clazz.getClassType() == ClassType.ONLINE) {
            return paidAt != null ? paidAt.toLocalDate().plusDays(10) : null;
        }
        return schedule != null ? schedule.getStartAt().toLocalDate().plusDays(1) : null;
    }

    private String normalizeFilter(String statusFilter) {
        if (statusFilter == null) {
            return "ALL";
        }
        return switch (statusFilter.trim().toUpperCase()) {
            case "UPCOMING", "RUNNING", "COMPLETED" -> statusFilter.trim().toUpperCase();
            default -> "ALL";
        };
    }

    private Pageable sanitizePageable(Pageable pageable) {
        int safeSize = Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE);
        return PageRequest.of(pageable.getPageNumber(), safeSize);
    }

    private Map<Integer, Payment> getPaymentMap(List<Reservation> reservations) {
        List<Order> orders = reservations.stream()
                .map(r -> r.getOrderItem().getOrder())
                .distinct()
                .toList();
        if (orders.isEmpty()) {
            return Map.of();
        }
        return paymentRepository.findByOrderIn(orders).stream()
                .collect(Collectors.toMap(p -> p.getOrder().getOrderId(), p -> p, (a, b) -> a));
    }

    private Map<Integer, Long> getOnlineLectureCountMap(List<Reservation> reservations) {
        List<Integer> onlineClassIds = reservations.stream()
                .map(Reservation::getClazz)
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

    private Map<Integer, Long> getRecentNoticeCountMap(List<Reservation> reservations, LocalDateTime since) {
        List<Integer> classIds = reservations.stream()
                .map(r -> r.getClazz().getClassId())
                .distinct()
                .toList();
        if (classIds.isEmpty()) {
            return Map.of();
        }
        return studyPostRepository.countRecentNoticesByClassIds(classIds, StudyPostType.NOTICE, since).stream()
                .collect(Collectors.toMap(
                        StudyPostRepository.NoticeCountProjection::getClassId,
                        StudyPostRepository.NoticeCountProjection::getNoticeCount
                ));
    }

    private Set<Integer> getReviewedReservationIds(List<Reservation> reservations) {
        List<Integer> reservationIds = reservations.stream()
                .map(Reservation::getReservationId)
                .toList();
        if (reservationIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(reviewRepository.findExistingReservationIds(reservationIds));
    }
}

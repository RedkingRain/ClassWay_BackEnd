package com.greenproject.classway.service;

import com.greenproject.classway.dto.MainReviewResponse;
import com.greenproject.classway.dto.MyReviewResponse;
import com.greenproject.classway.dto.ReviewWriteContextResponse;
import com.greenproject.classway.dto.ReviewWriteRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.entity.Review;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.ReviewRepository;
import com.greenproject.classway.repository.UserRepository;
import jakarta.persistence.EntityManager;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@AllArgsConstructor
public class ReviewService {
    private static final byte MAIN_REVIEW_RATING = 5;
    private static final int MAIN_REVIEW_SIZE = 3;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int MAX_PAGE_SIZE = 50;

    private final ReviewRepository reviewRepository;
    private final ReservationRepository reservationRepository;
    private final ClassEntityRepository classEntityRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;
    private final EntityManager entityManager;

    // 메인 후기: 공개 클래스의 5점 후기 중 최신 3개 (숨김, 삭제 제외)
    @Transactional(readOnly = true)
    public List<MainReviewResponse> getMainReviews() {
        List<Review> reviews = reviewRepository.findMainReviews(
                MAIN_REVIEW_RATING, ClassStatus.PUBLISHED, PageRequest.of(0, MAIN_REVIEW_SIZE));

        List<MainReviewResponse> result = new ArrayList<>();
        for (Review review : reviews) {
            Reservation reservation = review.getReservation();
            ClassEntity clazz = reservation.getClazz();

            result.add(MainReviewResponse.builder()
                    .reviewId(review.getReservationId())
                    .rating(review.getRating())
                    .content(review.getContent())
                    .writerNickname(reservation.getUser().getNickname())
                    .classId(clazz.getClassId())
                    .classTitle(clazz.getTitle())
                    .classType(clazz.getClassType().name())
                    .thumbnailUrl(clazz.getThumbnailUrl())
                    .build());
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Page<MyReviewResponse> getMyReviews(Pageable pageable) {
        User user = currentUser();
        int size = Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE);
        Pageable safePage = PageRequest.of(Math.max(pageable.getPageNumber(), 0), size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("reservationId")));
        return reviewRepository.findMyReviews(user.getId(), safePage)
                .map(review -> new MyReviewResponse(review.getReservationId(),
                        review.getReservation().getClazz().getClassId(),
                        review.getReservation().getClazz().getTitle(), review.getRating(),
                        review.getContent(), review.getCreatedAt()));
    }

    @Transactional(readOnly = true)
    public ReviewWriteContextResponse getWriteContext(Integer reservationId) {
        Reservation reservation = ownReservation(reservationId, currentUser());
        Payment payment = paymentRepository.findByOrder(reservation.getOrderItem().getOrder()).orElse(null);
        boolean hasReview = reviewRepository.existsById(reservationId);
        ClassEntity clazz = reservation.getClazz();
        return new ReviewWriteContextResponse(reservationId, clazz.getTitle(), clazz.getClassType().name(),
                clazz.getThumbnailUrl(), reservation.getSchedule() != null
                    ? reservation.getSchedule().getStartAt() : null,
                clazz.getRegion(), clazz.getTutor().getUser().getNickname(), hasReview,
                ReviewPolicy.canWrite(reservation, payment, hasReview, LocalDate.now(KST)),
                ReviewPolicy.availableDate(reservation, payment));
    }

    @Transactional
    public void writeReview(Integer reservationId, ReviewWriteRequest request) {
        User user = currentUser();
        Reservation reservation = ownReservation(reservationId, user);
        classEntityRepository.findByIdForReviewUpdate(reservation.getClazz().getClassId())
                .orElseThrow(() -> new ResourceNotFoundException("클래스를 찾을 수 없습니다."));
        orderRepository.findByOrderNoWithLock(reservation.getOrderItem().getOrder().getOrderNo())
                .orElseThrow(() -> new ResourceNotFoundException("주문을 찾을 수 없습니다."));
        entityManager.refresh(reservation);
        entityManager.refresh(reservation.getOrderItem());

        if (reviewRepository.existsById(reservationId)) {
            throw new ResourceConflictException("이미 후기를 작성한 클래스입니다.");
        }
        Payment payment = paymentRepository.findByOrder(reservation.getOrderItem().getOrder()).orElse(null);
        if (!ReviewPolicy.canWrite(reservation, payment, false, LocalDate.now(KST))) {
            throw new InvalidStateException("아직 후기를 작성할 수 없는 예약입니다.");
        }
        if (request.rating() == null) {
            throw new InvalidStateException("별점을 선택해 주세요.");
        }
        if (request.rating() < 1 || request.rating() > 5) {
            throw new InvalidStateException("별점은 1~5점 중에서 선택해 주세요.");
        }
        String content = request.content() == null ? "" : request.content().trim();
        if (content.length() < 10) {
            throw new InvalidStateException("후기는 10자 이상 입력해 주세요.");
        }
        if (content.length() > 500) {
            throw new InvalidStateException("후기는 500자 이하로 입력해 주세요.");
        }

        Review review = new Review();
        review.setReservation(reservation);
        review.setRating(request.rating());
        review.setContent(content);
        reviewRepository.saveAndFlush(review);
        refreshClassRating(reservation.getClazz().getClassId());
    }

    @Transactional
    public void deleteMyReviews(List<Integer> reviewIds) {
        User user = currentUser();
        Set<Integer> distinctIds = new LinkedHashSet<>(reviewIds);
        List<Review> reviews = reviewRepository.findAllById(distinctIds);
        if (reviews.size() != distinctIds.size() || reviews.stream().anyMatch(review ->
                !review.getReservation().getUser().getId().equals(user.getId()))) {
            throw new ResourceNotFoundException("삭제할 후기를 찾을 수 없습니다.");
        }
        List<Integer> classIds = reviews.stream().map(review -> review.getReservation().getClazz().getClassId())
                .distinct().sorted().toList();
        for (Integer classId : classIds) {
            classEntityRepository.findByIdForReviewUpdate(classId)
                    .orElseThrow(() -> new ResourceNotFoundException("클래스를 찾을 수 없습니다."));
        }
        for (Review review : reviews) {
            entityManager.refresh(review);
            if (review.getIsDeleted()) {
                throw new ResourceConflictException("이미 삭제된 후기가 있습니다. 목록을 새로고침해 주세요.");
            }
            review.setIsDeleted(true);
            review.setDeletedAt(LocalDateTime.now(KST));
        }
        reviewRepository.flush();
        classIds.forEach(this::refreshClassRating);
    }

    private void refreshClassRating(Integer classId) {
        Object[] summary = reviewRepository.summarizeVisibleReviews(classId).get(0);
        BigDecimal average = summary[1] == null ? BigDecimal.ZERO
                : BigDecimal.valueOf(((Number) summary[1]).doubleValue()).setScale(1, RoundingMode.HALF_UP);
        classEntityRepository.updateReviewStats(classId, ((Number) summary[0]).intValue(), average);
    }

    private User currentUser() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("사용자를 찾을 수 없습니다."));
    }

    private Reservation ownReservation(Integer reservationId, User user) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("예약을 찾을 수 없습니다."));
        if (!reservation.getUser().getId().equals(user.getId())) {
            throw new ResourceNotFoundException("예약을 찾을 수 없습니다.");
        }
        return reservation;
    }
}

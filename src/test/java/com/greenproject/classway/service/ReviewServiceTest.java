package com.greenproject.classway.service;

import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.entity.Review;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.OrderRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.ReviewRepository;
import com.greenproject.classway.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewServiceTest {
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ReviewService service = new ReviewService(reviews, reservations, classes,
            mock(OrderRepository.class), mock(PaymentRepository.class), users, mock(EntityManager.class));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anotherUsersReservationCannotBeOpenedForReview() {
        loginAs(1);
        when(reservations.findById(12)).thenReturn(Optional.of(reservation(2)));

        assertThrows(ResourceNotFoundException.class, () -> service.getWriteContext(12));
    }

    @Test
    void mixedOwnerBulkDeleteRejectsWholeRequest() {
        loginAs(1);
        Review ownReview = review(10, 1);
        Review otherReview = review(11, 2);
        when(reviews.findAllById(any())).thenReturn(List.of(ownReview, otherReview));

        assertThrows(ResourceNotFoundException.class, () -> service.deleteMyReviews(List.of(10, 11)));
        verify(classes, never()).findByIdForReviewUpdate(anyInt());
        verify(reviews, never()).flush();
    }

    private void loginAs(int userId) {
        User user = new User();
        user.setId(userId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("student@classway.test", null, List.of()));
        when(users.findByEmail("student@classway.test")).thenReturn(Optional.of(user));
    }

    private Reservation reservation(int userId) {
        User user = new User();
        user.setId(userId);
        Reservation reservation = new Reservation();
        reservation.setUser(user);
        return reservation;
    }

    private Review review(int reviewId, int userId) {
        Review review = new Review();
        review.setReservationId(reviewId);
        review.setReservation(reservation(userId));
        return review;
    }
}

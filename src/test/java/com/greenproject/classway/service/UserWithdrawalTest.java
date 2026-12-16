package com.greenproject.classway.service;

import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.OrderStatus;
import com.greenproject.classway.repository.AdminMemberRepository;
import com.greenproject.classway.repository.RefreshTokenRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.service.file.FileStorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserWithdrawalTest {
    private final UserRepository users = mock(UserRepository.class);
    private final AdminMemberRepository members = mock(AdminMemberRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final UserService service = new UserService(users, mock(FileStorageService.class),
            mock(com.greenproject.classway.service.file.FileValidator.class), members, reservations, tokens);

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void upcomingOfflineReservationBlocksWithdrawal() {
        User user = activeUser();
        when(reservations.countUpcomingOfflineReservations(eq(user.getId()), any(LocalDateTime.class))).thenReturn(1L);

        assertThrows(ResourceConflictException.class, service::withdraw);
        assertEquals(UserState.ACTIVE, user.getStatus());
        verify(tokens, never()).deleteAll(anyList());
    }

    @Test
    void noOfflineReservationStillShowsRefundWarningWhenAnotherReasonBlocksWithdrawal() {
        User user = activeUser();
        when(users.findByEmail("student@classway.test")).thenReturn(Optional.of(user));
        when(members.countOrdersByStatus(user.getId(), OrderStatus.PENDING)).thenReturn(1L);

        var eligibility = service.getWithdrawalEligibility();

        assertFalse(eligibility.canWithdraw());
        assertFalse(eligibility.hasUpcomingOfflineReservations());
    }

    @Test
    void upcomingOfflineReservationIsReportedSeparately() {
        User user = activeUser();
        when(users.findByEmail("student@classway.test")).thenReturn(Optional.of(user));
        when(reservations.countUpcomingOfflineReservations(eq(user.getId()), any(LocalDateTime.class))).thenReturn(1L);

        var eligibility = service.getWithdrawalEligibility();

        assertFalse(eligibility.canWithdraw());
        assertTrue(eligibility.hasUpcomingOfflineReservations());
    }

    @Test
    void withdrawalSetsTimestampAndRevokesRefreshTokens() {
        User user = activeUser();
        when(tokens.findByUserId(user.getId())).thenReturn(List.of());

        service.withdraw();

        assertEquals(UserState.WITHDRAWN, user.getStatus());
        assertNotNull(user.getWithdrawnAt());
        verify(tokens).deleteAll(anyList());
    }

    @Test
    void publishedTutorClassBlocksWithdrawal() {
        User user = activeUser();
        user.setRole(UserRole.TUTOR);
        when(members.countTutorClassesByStatus(user.getId(), ClassStatus.PUBLISHED)).thenReturn(1L);

        assertThrows(ResourceConflictException.class, service::withdraw);
        assertEquals(UserState.ACTIVE, user.getStatus());
    }

    @Test
    void pendingOrderBlocksWithdrawal() {
        User user = activeUser();
        when(members.countOrdersByStatus(user.getId(), OrderStatus.PENDING)).thenReturn(1L);

        assertThrows(ResourceConflictException.class, service::withdraw);
        assertEquals(UserState.ACTIVE, user.getStatus());
    }

    private User activeUser() {
        User user = new User();
        user.setId(12);
        user.setStatus(UserState.ACTIVE);
        user.setPointBalance(200);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("student@classway.test", null, List.of()));
        when(users.findByEmailForUpdate("student@classway.test")).thenReturn(Optional.of(user));
        return user;
    }
}

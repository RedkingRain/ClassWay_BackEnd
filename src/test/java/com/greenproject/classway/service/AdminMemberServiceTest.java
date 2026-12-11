package com.greenproject.classway.service;

import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.AdminMemberRepository;
import com.greenproject.classway.repository.RefreshTokenRepository;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;

class AdminMemberServiceTest {
    private final AdminMemberRepository members = mock(AdminMemberRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final TutorRepository tutors = mock(TutorRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final AuthService authService = mock(AuthService.class);
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final AdminMemberService service =
            new AdminMemberService(members, users, tutors, refreshTokens, authService, passwordEncoder);

    @BeforeEach
    void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@classway.test", null, List.of()));
        when(users.findByEmail("admin@classway.test"))
                .thenReturn(Optional.of(user(1, UserRole.ADMIN, UserState.ACTIVE)));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 삭제는_회원_행을_지우지_않고_비활성화한다() {
        User member = user(2, UserRole.STUDENT, UserState.ACTIVE);
        when(members.findByIdForUpdate(2)).thenReturn(Optional.of(member));
        when(refreshTokens.findByUserId(2)).thenReturn(List.of());

        service.deleteMember(2);

        assertEquals(UserState.DISABLED, member.getStatus());
        assertNotNull(member.getWithdrawnAt());
        verify(refreshTokens).deleteAll(List.of());
    }

    @Test
    void 진행_중인_예약이_있으면_계정을_삭제하지_않는다() {
        User member = user(2, UserRole.STUDENT, UserState.ACTIVE);
        when(members.findByIdForUpdate(2)).thenReturn(Optional.of(member));
        when(members.countReservationsByStatus(2, ReservationStatus.RESERVED)).thenReturn(1L);

        assertThrows(ResourceConflictException.class, () -> service.deleteMember(2));
        assertEquals(UserState.ACTIVE, member.getStatus());
        assertNull(member.getWithdrawnAt());
    }

    @Test
    void 공개_중인_클래스가_있는_강사는_계정을_삭제하지_않는다() {
        User member = user(2, UserRole.TUTOR, UserState.ACTIVE);
        when(members.findByIdForUpdate(2)).thenReturn(Optional.of(member));
        when(members.countTutorClassesByStatus(2, ClassStatus.PUBLISHED)).thenReturn(1L);

        assertThrows(ResourceConflictException.class, () -> service.deleteMember(2));
        assertEquals(UserState.ACTIVE, member.getStatus());
        assertNull(member.getWithdrawnAt());
    }

    @Test
    void 승인된_강사_신청이_없으면_강사_권한을_부여하지_않는다() {
        User member = user(2, UserRole.STUDENT, UserState.ACTIVE);
        when(members.findByIdForUpdate(2)).thenReturn(Optional.of(member));

        assertThrows(ResourceConflictException.class, () -> service.changeRole(2, UserRole.TUTOR));
        assertEquals(UserRole.STUDENT, member.getRole());
    }

    @Test
    void 다른_관리자의_권한은_변경할_수_있다() {
        User otherAdmin = user(3, UserRole.ADMIN, UserState.ACTIVE);
        when(members.findByIdForUpdate(3)).thenReturn(Optional.of(otherAdmin));

        assertEquals(UserRole.STUDENT, service.changeRole(3, UserRole.STUDENT).getRole());
        assertEquals(UserRole.STUDENT, otherAdmin.getRole());
    }

    @Test
    void 다른_관리자에게_임시_비밀번호를_발급하고_저장한다() {
        User otherAdmin = user(3, UserRole.ADMIN, UserState.ACTIVE);
        otherAdmin.setEmail("other@classway.test");
        otherAdmin.setLoginFailCount(5);
        otherAdmin.setLockedUntil(LocalDateTime.now().plusHours(1));
        when(members.findByIdForUpdate(3)).thenReturn(Optional.of(otherAdmin));
        when(refreshTokens.findByUserId(3)).thenReturn(List.of());
        TransactionSynchronizationManager.initSynchronization();

        service.requestPasswordReset(3);

        verify(authService, never()).sendTemporaryPasswordEmail(eq("other@classway.test"), anyString());
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);

        ArgumentCaptor<String> password = ArgumentCaptor.forClass(String.class);
        verify(authService).sendTemporaryPasswordEmail(eq("other@classway.test"), password.capture());
        assertEquals(16, password.getValue().length());
        assertTrue(passwordEncoder.matches(password.getValue(), otherAdmin.getPassword()));
        assertEquals(0, otherAdmin.getLoginFailCount());
        assertNull(otherAdmin.getLockedUntil());
        verify(refreshTokens).deleteAll(List.of());
    }

    @Test
    void 커밋_후_메일_발송이_실패하면_변경된_비밀번호_상태를_알린다() {
        User member = user(3, UserRole.ADMIN, UserState.ACTIVE);
        member.setEmail("other@classway.test");
        when(members.findByIdForUpdate(3)).thenReturn(Optional.of(member));
        when(refreshTokens.findByUserId(3)).thenReturn(List.of());
        doThrow(new MailSendException("smtp"))
                .when(authService).sendTemporaryPasswordEmail(eq("other@classway.test"), anyString());
        TransactionSynchronizationManager.initSynchronization();

        service.requestPasswordReset(3);

        ResourceConflictException error = assertThrows(ResourceConflictException.class, () ->
                TransactionSynchronizationManager.getSynchronizations()
                        .forEach(TransactionSynchronization::afterCommit));
        assertTrue(error.getMessage().contains("비밀번호는 변경되었지만"));
    }

    @Test
    void 다른_관리자의_계정을_비활성화할_수_있다() {
        User otherAdmin = user(3, UserRole.ADMIN, UserState.ACTIVE);
        when(members.findByIdForUpdate(3)).thenReturn(Optional.of(otherAdmin));
        when(refreshTokens.findByUserId(3)).thenReturn(List.of());

        service.deleteMember(3);

        assertEquals(UserState.DISABLED, otherAdmin.getStatus());
    }

    @Test
    void 본인_관리자_계정은_변경하지_않는다() {
        when(members.findByIdForUpdate(1)).thenReturn(Optional.of(user(1, UserRole.ADMIN, UserState.ACTIVE)));

        assertThrows(AuthorizationFailureException.class, () -> service.changeRole(1, UserRole.STUDENT));
    }

    private static User user(int id, UserRole role, UserState status) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        user.setStatus(status);
        return user;
    }
}

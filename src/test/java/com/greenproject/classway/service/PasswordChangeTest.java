package com.greenproject.classway.service;

import com.greenproject.classway.dto.PasswordChangeRequest;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.UserProvider;
import com.greenproject.classway.repository.AccessTokenBlacklistRepository;
import com.greenproject.classway.repository.EmailVerificationRepository;
import com.greenproject.classway.repository.RefreshTokenRepository;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.TutorsCareerFileRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.security.JwtTokenProvider;
import com.greenproject.classway.service.file.FileStorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PasswordChangeTest {
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final AccessTokenBlacklistRepository blacklist = mock(AccessTokenBlacklistRepository.class);
    private final JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AuthService service = new AuthService(users, mock(TutorRepository.class), tokens, blacklist,
            mock(TutorsCareerFileRepository.class), mock(AuthenticationManager.class), tokenProvider, encoder,
            mock(FileStorageService.class), mock(com.greenproject.classway.service.file.FileValidator.class),
            mock(EmailVerificationRepository.class), mock(JavaMailSender.class));

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void wrongCurrentPasswordDoesNotChangeCredentials() {
        User user = loginUser();

        assertThrows(InvalidStateException.class, () -> service.changePassword(
                new PasswordChangeRequest("wrong", "abcdefgh12!!", "abcdefgh12!!"), "token"));

        assertEquals("stored-hash", user.getPassword());
        verify(users, never()).save(any(User.class));
        verify(blacklist, never()).save(any());
    }

    @Test
    void socialAccountCannotSetPassword() {
        User user = loginUser();
        user.setProvider(UserProvider.GOOGLE);

        assertThrows(InvalidStateException.class, () -> service.changePassword(
                new PasswordChangeRequest("old-password", "abcdefgh12!!", "abcdefgh12!!"), "token"));

        assertEquals("stored-hash", user.getPassword());
        verify(users, never()).save(any(User.class));
    }

    @Test
    void changePasswordRevokesCurrentSession() {
        User user = loginUser();
        when(encoder.matches("old-password", "stored-hash")).thenReturn(true);
        when(encoder.encode("abcdefgh12!!")).thenReturn("new-hash");
        when(tokenProvider.getExpirationToken("token")).thenReturn(new Date(System.currentTimeMillis() + 3600000));
        when(tokens.findByUserId(user.getId())).thenReturn(List.of());

        service.changePassword(new PasswordChangeRequest("old-password", "abcdefgh12!!", "abcdefgh12!!"), "token");

        assertEquals("new-hash", user.getPassword());
        verify(users).save(user);
        verify(tokens).deleteAll(any());
        verify(blacklist).save(any());
    }

    private User loginUser() {
        User user = new User();
        user.setId(21);
        user.setEmail("member@classway.test");
        user.setPassword("stored-hash");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of()));
        when(users.findByEmailForUpdate(user.getEmail())).thenReturn(Optional.of(user));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        return user;
    }
}

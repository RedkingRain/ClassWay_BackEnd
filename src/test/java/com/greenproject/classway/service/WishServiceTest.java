package com.greenproject.classway.service;

import com.greenproject.classway.entity.User;
import com.greenproject.classway.entity.WishId;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.repository.WishRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WishServiceTest {
    private final WishRepository wishes = mock(WishRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final WishService service = new WishService(wishes, users, classes);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anotherUsersWishRejectsEntireSelection() {
        User user = new User();
        user.setId(1);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("student@classway.test", null, List.of()));
        when(users.findByEmailForUpdate("student@classway.test")).thenReturn(Optional.of(user));
        when(wishes.existsById(new WishId(1, 10))).thenReturn(true);

        assertThrows(ResourceNotFoundException.class, () -> service.deleteMyWishes(List.of(10, 11)));
        verify(wishes, never()).deleteById(new WishId(1, 10));
        verify(classes, never()).decreaseWishCount(10);
    }
}

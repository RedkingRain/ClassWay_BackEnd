package com.greenproject.classway.service;

import com.greenproject.classway.entity.ClassQna;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassQnaRepository;
import com.greenproject.classway.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClassQnaServiceTest {
    private final ClassQnaRepository qnas = mock(ClassQnaRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ClassQnaService service = new ClassQnaService(qnas, mock(ClassEntityRepository.class), users);

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anotherUsersQnaRejectsEntireSelection() {
        User user = new User();
        user.setId(1);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("student@classway.test", null, List.of()));
        when(users.findByEmail("student@classway.test")).thenReturn(Optional.of(user));

        ClassQna ownQna = qna(10, 1);
        ClassQna otherQna = qna(11, 2);
        when(qnas.findAllForMyDelete(List.of(10, 11))).thenReturn(List.of(ownQna, otherQna));

        assertThrows(ResourceNotFoundException.class, () -> service.deleteMyQnas(List.of(10, 11)));
        assertFalse(ownQna.getIsDeleted());
        verify(qnas, never()).flush();
    }

    private ClassQna qna(int qnaId, int userId) {
        User writer = new User();
        writer.setId(userId);
        ClassQna qna = new ClassQna();
        qna.setQnaId(qnaId);
        qna.setUser(writer);
        return qna;
    }
}

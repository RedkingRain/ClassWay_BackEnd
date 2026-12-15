package com.greenproject.classway.service;

import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.Lecture;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.repository.ClassChapterRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassImageFileRepository;
import com.greenproject.classway.repository.ClassQnaRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.LectureRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.StudyPostFileRepository;
import com.greenproject.classway.repository.StudyPostRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.service.file.FileStorageService;
import com.greenproject.classway.service.file.FileValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudyServiceFirstWatchedTest {
    private final UserRepository users = mock(UserRepository.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final ClassChapterRepository chapters = mock(ClassChapterRepository.class);
    private final LectureRepository lectures = mock(LectureRepository.class);

    private final StudyService service = new StudyService(
            users, classes, reservations, chapters, lectures,
            mock(StudyPostRepository.class), mock(ClassImageFileRepository.class),
            mock(ClassScheduleRepository.class), mock(StudyPostFileRepository.class),
            mock(FileStorageService.class), mock(FileValidator.class),
            mock(ClassQnaRepository.class), mock(AlarmService.class),
            mock(ApplicationEventPublisher.class)
    );

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void studentViewingNonPreviewLectureMarksFirstWatchedAt() {
        setupCommon(UserRole.STUDENT, false, 99);

        service.getLecture(10, 100);

        verify(reservations).markFirstWatchedIfNull(eq(1), eq(10), any(LocalDateTime.class));
    }

    @Test
    void studentViewingPreviewLectureDoesNotMarkFirstWatchedAt() {
        setupCommon(UserRole.STUDENT, true, 99);

        service.getLecture(10, 100);

        verify(reservations, never()).markFirstWatchedIfNull(any(), any(), any());
    }

    @Test
    void tutorViewingOwnLectureDoesNotMarkFirstWatchedAt() {
        setupCommon(UserRole.TUTOR, false, 1);

        service.getLecture(10, 100);

        verify(reservations, never()).markFirstWatchedIfNull(any(), any(), any());
    }

    private void setupCommon(UserRole role, boolean isPreview, int tutorUserId) {
        String email = "user@classway.test";
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(email, null, List.of())
        );

        User loginUser = new User();
        loginUser.setId(1);
        loginUser.setEmail(email);
        loginUser.setRole(role);

        User tutorUser = new User();
        tutorUser.setId(tutorUserId);
        tutorUser.setNickname("강사");
        Tutor tutor = new Tutor();
        tutor.setUser(tutorUser);

        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(10);
        clazz.setTitle("테스트 클래스");
        clazz.setTutor(tutor);

        Lecture lecture = new Lecture();
        lecture.setLectureId(100);
        lecture.setClassId(10);
        lecture.setChapterId(1);
        lecture.setTitle("1강");
        lecture.setIsPreview(isPreview);

        when(users.findByEmail(email)).thenReturn(Optional.of(loginUser));
        when(classes.findById(10)).thenReturn(Optional.of(clazz));
        when(reservations.countStudyReservation(eq(1), eq(10), any())).thenReturn(1L);
        when(lectures.findClassLecture(10, 100)).thenReturn(Optional.of(lecture));
        when(chapters.findByClazz_ClassIdOrderBySortOrderAsc(10)).thenReturn(List.of());
        when(lectures.findByClassIdOrderBySortOrderAsc(10)).thenReturn(List.of());
    }
}

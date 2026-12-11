package com.greenproject.classway.service;

import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassQna;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.repository.ClassQnaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TutorQnaServiceTest {
    @Mock TutorProfileService tutorProfileService;
    @Mock ClassQnaRepository classQnaRepository;
    @Mock AlarmService alarmService;
    @InjectMocks TutorQnaService service;

    private Tutor tutor;
    private ClassQna qna;
    private User student;

    @BeforeEach
    void setUp() {
        tutor = new Tutor();
        tutor.setTutorId(3);
        tutor.setUser(new User());
        student = new User();
        student.setQnaAlarm(true);
        ClassEntity clazz = new ClassEntity();
        clazz.setClassId(9);
        qna = new ClassQna();
        qna.setQnaId(12);
        qna.setClazz(clazz);
        qna.setUser(student);
    }

    @Test
    void 본인_클래스_문의에_답변하면_수강생에게_알린다() {
        when(tutorProfileService.approvedTutor()).thenReturn(tutor);
        when(classQnaRepository.findTutorQnaForUpdate(12, 3)).thenReturn(Optional.of(qna));

        service.createAnswer(12, "  답변입니다.  ");

        assertEquals("답변입니다.", qna.getAnswer());
        verify(alarmService).send(student, AlarmType.QNA, "클래스 Q&A에 답변이 등록되었습니다.", "/classes/9");
    }

    @Test
    void 다른_강사의_문의에는_답변하지_못한다() {
        when(tutorProfileService.approvedTutor()).thenReturn(tutor);
        when(classQnaRepository.findTutorQnaForUpdate(12, 3)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.createAnswer(12, "답변"));

        verify(alarmService, never()).send(any(), any(), any(), any());
    }

    @Test
    void 이미_답변한_문의에는_등록_API로_덮어쓸_수_없다() {
        qna.setAnswer("기존 답변");
        when(tutorProfileService.approvedTutor()).thenReturn(tutor);
        when(classQnaRepository.findTutorQnaForUpdate(12, 3)).thenReturn(Optional.of(qna));

        assertThrows(ResourceConflictException.class, () -> service.createAnswer(12, "새 답변"));

        assertEquals("기존 답변", qna.getAnswer());
        verify(alarmService, never()).send(any(), any(), any(), any());
    }
}

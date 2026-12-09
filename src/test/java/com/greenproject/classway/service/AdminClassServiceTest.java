package com.greenproject.classway.service;

import com.greenproject.classway.dto.AdminClassStatusRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.CategoryRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminClassServiceTest {
    @Mock UserRepository userRepository;
    @Mock ClassEntityRepository classEntityRepository;
    @Mock ClassScheduleRepository classScheduleRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock ReservationRepository reservationRepository;
    @Mock AlarmService alarmService;
    @Mock ApplicationEventPublisher eventPublisher;
    @InjectMocks AdminClassService service;

    private User tutorUser;
    private ClassEntity clazz;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@example.com", null));
        User admin = new User();
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserState.ACTIVE);
        when(userRepository.findByEmail("admin@example.com")).thenReturn(Optional.of(admin));
        tutorUser = new User();
        Tutor tutor = new Tutor();
        tutor.setUser(tutorUser);
        clazz = new ClassEntity();
        clazz.setClassId(7);
        clazz.setTutor(tutor);
        clazz.setClassType(ClassType.ONLINE);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 승인하면_비공개로_전환하고_강사에게_알린다() {
        clazz.setStatus(ClassStatus.PENDING);
        when(classEntityRepository.findById(7)).thenReturn(Optional.of(clazz));
        when(classEntityRepository.changeStatus(7, ClassStatus.PENDING, ClassStatus.HIDDEN)).thenReturn(1);

        service.changeStatus(7, new AdminClassStatusRequest(ClassStatus.PENDING, ClassStatus.HIDDEN));

        verify(alarmService).send(eq(tutorUser), eq(AlarmType.CLASS), eq("클래스가 승인되었습니다."), eq("/instructor/classes"));
    }

    @Test
    void 반려하면_임시저장으로_돌린다() {
        clazz.setStatus(ClassStatus.PENDING);
        when(classEntityRepository.findById(7)).thenReturn(Optional.of(clazz));
        when(classEntityRepository.changeStatus(7, ClassStatus.PENDING, ClassStatus.DRAFT)).thenReturn(1);

        service.changeStatus(7, new AdminClassStatusRequest(ClassStatus.PENDING, ClassStatus.DRAFT));

        verify(alarmService).send(eq(tutorUser), eq(AlarmType.CLASS), eq("클래스 게시 신청이 반려되었습니다."), eq("/instructor/classes"));
    }

    @Test
    void 상태가_이미_바뀌었으면_다른_클래스를_수정하지_않는다() {
        clazz.setStatus(ClassStatus.HIDDEN);
        when(classEntityRepository.findById(7)).thenReturn(Optional.of(clazz));

        assertThrows(ResourceConflictException.class,
                () -> service.changeStatus(7, new AdminClassStatusRequest(ClassStatus.PUBLISHED, ClassStatus.STOPPED)));

        verify(classEntityRepository, never()).changeStatus(eq(7), any(), any());
        verify(alarmService, never()).send(any(), any(), any(), any());
    }

    @Test
    void 오프라인_판매_중지는_남은_회차를_취소하고_환불_작업을_시작한다() {
        clazz.setStatus(ClassStatus.PUBLISHED);
        clazz.setClassType(ClassType.OFFLINE);
        ClassSchedule schedule = new ClassSchedule();
        schedule.setStatus(ScheduleStatus.FULL);
        when(classEntityRepository.findById(7)).thenReturn(Optional.of(clazz));
        when(classEntityRepository.changeStatus(7, ClassStatus.PUBLISHED, ClassStatus.STOPPED)).thenReturn(1);
        when(classScheduleRepository.findUpcomingSchedules(eq(7), any(), eq(List.of(ScheduleStatus.OPEN, ScheduleStatus.FULL))))
                .thenReturn(List.of(schedule));

        service.changeStatus(7, new AdminClassStatusRequest(ClassStatus.PUBLISHED, ClassStatus.STOPPED));

        assertEquals(ScheduleStatus.CANCELED, schedule.getStatus());
        verify(eventPublisher).publishEvent(new AdminClassStoppedEvent(7));
    }
}

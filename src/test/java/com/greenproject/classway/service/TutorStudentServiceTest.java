package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorClassDetailResponse;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.ReservationRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TutorStudentServiceTest {
    private final TutorClassService classService = mock(TutorClassService.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final TutorStudentService service = new TutorStudentService(classService,
            mock(ClassScheduleRepository.class), reservations);

    @Test
    void onlineStudentsAreQueriedWithoutSchedule() {
        when(classService.getTutorClassDetail(7, "tutor@example.com"))
                .thenReturn(TutorClassDetailResponse.builder().classType(ClassType.ONLINE).build());
        when(reservations.findTutorStudents(7, null, null, null)).thenReturn(List.of());

        assertEquals(0, service.getStudents(7, null, "ALL", null, "tutor@example.com").totalCount());
        verify(reservations).findTutorStudents(7, null, null, null);
        assertThrows(InvalidStateException.class,
                () -> service.getStudents(7, 12, "ALL", null, "tutor@example.com"));
    }
}

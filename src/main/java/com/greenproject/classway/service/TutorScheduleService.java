package com.greenproject.classway.service;

import com.greenproject.classway.dto.TutorClassDetailResponse;
import com.greenproject.classway.dto.TutorScheduleCapacityRequest;
import com.greenproject.classway.dto.TutorScheduleCreateRequest;
import com.greenproject.classway.dto.TutorScheduleResponse;
import com.greenproject.classway.dto.TutorScheduleSaveRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class TutorScheduleService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 과도한 일괄 생성을 막기 위해 임시로 정한 상한이다. 기획에서 기간 정책을 확정하면 조정한다.
    private static final int MAX_RANGE_YEARS = 1;

    private final TutorClassService tutorClassService;
    private final ClassEntityRepository classEntityRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final OrderItemRepository orderItemRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public TutorScheduleResponse getSchedules(Integer classId, String email) {
        TutorClassDetailResponse detail = requireOfflineClass(classId, email);
        List<TutorScheduleResponse.ScheduleItem> schedules = classScheduleRepository
                .findByClazz_ClassIdOrderByStartAtAsc(classId).stream()
                .map(this::toItem).toList();
        return new TutorScheduleResponse(classId, detail.getTitle(), detail.getThumbnailUrl(),
                detail.getAddress(), detail.getStatus(), schedules);
    }

    // 강의 잠금을 기다리는 동안 다른 요청이 등록한 회차도 중복 검사에 포함한다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int createSchedules(Integer classId, String email, TutorScheduleCreateRequest request) {
        requireEditableClass(classId, email);
        LocalDate startDate = request.startDate();
        LocalDate endDate = request.endDate();
        if (startDate.isAfter(endDate) || endDate.isAfter(startDate.plusYears(MAX_RANGE_YEARS))) {
            throw new InvalidStateException("회차 생성 기간은 시작일 이후 최대 1년까지 선택할 수 있습니다.");
        }
        if (request.runningMinutes() >= 24 * 60) {
            throw new InvalidStateException("진행 시간은 24시간 미만이어야 합니다.");
        }

        LocalDateTime now = LocalDateTime.now(KST);
        List<ClassSchedule> existing = classScheduleRepository.findByClazz_ClassIdOrderByStartAtAsc(classId);
        List<ClassSchedule> created = new ArrayList<>();
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            if (!request.daysOfWeek().contains(date.getDayOfWeek())) continue;
            LocalDateTime startAt = LocalDateTime.of(date, request.startTime());
            if (!startAt.isAfter(now)) {
                throw new InvalidStateException("지난 시각에는 회차를 만들 수 없습니다.");
            }
            LocalDateTime endAt = startAt.plusMinutes(request.runningMinutes());
            boolean overlaps = existing.stream().filter(schedule -> schedule.getStatus() != ScheduleStatus.CANCELED)
                    .anyMatch(schedule -> overlaps(startAt, endAt, schedule));
            if (overlaps) {
                throw new InvalidStateException("같은 시간대에 이미 등록된 일정이 있습니다.");
            }
            ClassSchedule schedule = new ClassSchedule();
            schedule.setClazz(classEntityRepository.getReferenceById(classId));
            schedule.setStartAt(startAt);
            schedule.setRunningTime(LocalTime.of(request.runningMinutes() / 60,
                    request.runningMinutes() % 60));
            schedule.setCapacity(request.capacity());
            created.add(schedule);
        }
        if (created.isEmpty()) {
            throw new InvalidStateException("선택한 기간과 요일에 해당하는 회차가 없습니다.");
        }
        classScheduleRepository.saveAll(created);
        return created.size();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveChanges(Integer classId, String email, TutorScheduleSaveRequest request) {
        ClassEntity clazz = requireEditableClass(classId, email);
        Set<Integer> changedIds = new HashSet<>();
        for (TutorScheduleSaveRequest.CapacityChange change : request.capacities()) {
            if (!changedIds.add(change.scheduleId())) {
                throw new InvalidStateException("같은 회차에 여러 변경을 동시에 적용할 수 없습니다.");
            }
        }
        for (Integer scheduleId : request.cancelIds()) {
            if (!changedIds.add(scheduleId)) {
                throw new InvalidStateException("같은 회차에 여러 변경을 동시에 적용할 수 없습니다.");
            }
        }
        for (Integer scheduleId : request.deleteIds()) {
            if (!changedIds.add(scheduleId)) {
                throw new InvalidStateException("같은 회차에 여러 변경을 동시에 적용할 수 없습니다.");
            }
        }

        for (TutorScheduleSaveRequest.CapacityChange change : request.capacities()) {
            updateCapacity(classId, change.scheduleId(), email, new TutorScheduleCapacityRequest(change.capacity()));
        }
        for (Integer scheduleId : request.cancelIds()) cancelSchedule(classId, scheduleId);
        for (Integer scheduleId : request.deleteIds()) deleteSchedule(classId, scheduleId, email);
        classScheduleRepository.flush();

        LocalDateTime now = LocalDateTime.now(KST);
        if (!request.create().isEmpty()) {
            LocalDate firstDate = request.create().stream().map(item -> item.startAt().toLocalDate())
                    .min(LocalDate::compareTo).orElseThrow();
            LocalDate lastDate = request.create().stream().map(item -> item.startAt().toLocalDate())
                    .max(LocalDate::compareTo).orElseThrow();
            if (lastDate.isAfter(firstDate.plusYears(MAX_RANGE_YEARS))) {
                throw new InvalidStateException("회차 생성 기간은 시작일 이후 최대 1년까지 선택할 수 있습니다.");
            }
        }
        List<ClassSchedule> existing = new ArrayList<>(classScheduleRepository.findByClazz_ClassIdOrderByStartAtAsc(classId));
        List<ClassSchedule> created = new ArrayList<>();
        for (TutorScheduleSaveRequest.NewSchedule item : request.create()) {
            if (!item.startAt().isAfter(now) || item.runningMinutes() >= 24 * 60) {
                throw new InvalidStateException("회차 시작 시각과 진행 시간을 확인해 주세요.");
            }
            LocalDateTime endAt = item.startAt().plusMinutes(item.runningMinutes());
            if (existing.stream().filter(schedule -> schedule.getStatus() != ScheduleStatus.CANCELED)
                    .anyMatch(schedule -> overlaps(item.startAt(), endAt, schedule))) {
                throw new InvalidStateException("같은 시간대에 이미 등록된 일정이 있습니다.");
            }
            ClassSchedule schedule = new ClassSchedule();
            schedule.setClazz(clazz);
            schedule.setStartAt(item.startAt());
            schedule.setRunningTime(LocalTime.of(item.runningMinutes() / 60, item.runningMinutes() % 60));
            schedule.setCapacity(item.capacity());
            created.add(schedule);
            existing.add(schedule);
        }
        classScheduleRepository.saveAll(created);
    }

    @Transactional
    public void updateCapacity(Integer classId, Integer scheduleId, String email,
                               TutorScheduleCapacityRequest request) {
        requireEditableClass(classId, email);
        ClassSchedule schedule = editableSchedule(classId, scheduleId);
        if (request.capacity() < schedule.getReservedCount()) {
            throw new InvalidStateException("현재 예약 인원보다 정원을 작게 설정할 수 없습니다.");
        }
        schedule.setCapacity(request.capacity());
        schedule.setStatus(schedule.getReservedCount().equals(request.capacity())
                ? ScheduleStatus.FULL : ScheduleStatus.OPEN);
    }

    @Transactional
    public void deleteSchedule(Integer classId, Integer scheduleId, String email) {
        requireEditableClass(classId, email);
        ClassSchedule schedule = editableSchedule(classId, scheduleId);
        if (schedule.getReservedCount() > 0 || orderItemRepository.existsBySchedule_ScheduleId(scheduleId)) {
            throw new InvalidStateException("예약이나 주문이 없는 회차만 삭제할 수 있습니다.");
        }
        classScheduleRepository.delete(schedule);
    }

    private void cancelSchedule(Integer classId, Integer scheduleId) {
        ClassSchedule schedule = editableSchedule(classId, scheduleId);
        schedule.setStatus(ScheduleStatus.CANCELED);
        // 일괄 저장이 모두 성공한 뒤에만 해당 회차의 예약자 전원을 환불한다.
        eventPublisher.publishEvent(new TutorScheduleCanceledEvent(scheduleId));
    }

    private TutorClassDetailResponse requireOfflineClass(Integer classId, String email) {
        TutorClassDetailResponse detail = tutorClassService.getTutorClassDetail(classId, email);
        if (detail.getClassType() != ClassType.OFFLINE) {
            throw new InvalidStateException("오프라인 클래스만 회차를 관리할 수 있습니다.");
        }
        return detail;
    }

    private ClassEntity requireEditableClass(Integer classId, String email) {
        requireOfflineClass(classId, email);
        ClassEntity clazz = classEntityRepository.findByIdWithLock(classId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 클래스입니다."));
        tutorClassService.validateEditableClassStatus(clazz.getStatus());
        return clazz;
    }

    private ClassSchedule editableSchedule(Integer classId, Integer scheduleId) {
        ClassSchedule schedule = classScheduleRepository.findByIdWithLock(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("회차를 찾을 수 없습니다."));
        if (!schedule.getClazz().getClassId().equals(classId)) {
            throw new ResourceNotFoundException("회차를 찾을 수 없습니다.");
        }
        if (!schedule.getStartAt().toLocalDate().isAfter(LocalDate.now(KST))
                || schedule.getStatus() == ScheduleStatus.CANCELED || schedule.getStatus() == ScheduleStatus.DONE) {
            throw new InvalidStateException("수업 당일 또는 지난 회차는 변경할 수 없습니다.");
        }
        return schedule;
    }

    private boolean overlaps(LocalDateTime start, LocalDateTime end, ClassSchedule existing) {
        LocalTime runningTime = existing.getRunningTime();
        LocalDateTime existingEnd = runningTime == null ? existing.getStartAt().plusMinutes(1)
                : existing.getStartAt().plusHours(runningTime.getHour()).plusMinutes(runningTime.getMinute());
        return start.isBefore(existingEnd) && existing.getStartAt().isBefore(end);
    }

    private TutorScheduleResponse.ScheduleItem toItem(ClassSchedule schedule) {
        LocalTime runningTime = schedule.getRunningTime();
        Integer runningMinutes = runningTime == null ? null : runningTime.getHour() * 60 + runningTime.getMinute();
        ScheduleStatus status = schedule.getStatus();
        LocalDateTime endAt = schedule.getStartAt().plusMinutes(runningMinutes == null ? 0 : runningMinutes);
        if ((status == ScheduleStatus.OPEN || status == ScheduleStatus.FULL)
                && !endAt.isAfter(LocalDateTime.now(KST))) status = ScheduleStatus.DONE;
        return new TutorScheduleResponse.ScheduleItem(schedule.getScheduleId(), schedule.getStartAt(),
                runningMinutes, schedule.getCapacity(), schedule.getReservedCount(), status);
    }
}

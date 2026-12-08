package com.greenproject.classway.service;

import com.greenproject.classway.dto.AdminClassResponse;
import com.greenproject.classway.dto.AdminClassStatusRequest;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.exceptions.AuthorizationFailureException;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.AlarmType;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
import com.greenproject.classway.global.ScheduleStatus;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.CategoryRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AdminClassService {
    private final UserRepository userRepository;
    private final ClassEntityRepository classEntityRepository;
    private final ClassScheduleRepository classScheduleRepository;
    private final OrderItemRepository orderItemRepository;
    private final CategoryRepository categoryRepository;
    private final ReservationRepository reservationRepository;
    private final AlarmService alarmService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public AdminClassResponse getClasses(ClassStatus status, Integer categoryId, String keyword, int page, int size) {
        requireAdmin();
        if (status == ClassStatus.DRAFT) {
            throw new InvalidStateException("임시저장 클래스는 관리자 목록에서 조회할 수 없습니다.");
        }
        String search = keyword == null || keyword.isBlank() ? null : keyword.trim();
        int safePage = Math.max(0, page);
        int safeSize = size <= 0 ? 10 : Math.min(size, 50);
        Page<ClassEntity> result = classEntityRepository.searchAdminClasses(
                status, categoryId, search,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "classId")));
        List<Integer> ids = result.getContent().stream().map(ClassEntity::getClassId).toList();
        Map<Integer, Long> counts = ids.isEmpty() ? Map.of()
                : reservationRepository.countReservationsByClassIds(ids,
                        List.of(ReservationStatus.RESERVED, ReservationStatus.COMPLETED)).stream()
                .collect(Collectors.toMap(ReservationRepository.ReservationCountProjection::getClassId,
                        ReservationRepository.ReservationCountProjection::getStudentCount));
        Map<Integer, Long> offlineCounts = ids.isEmpty() ? Map.of()
                : classScheduleRepository.summarizeSchedulesByClassIds(ids).stream()
                .collect(Collectors.toMap(ClassScheduleRepository.OfflineSummaryProjection::getClassId,
                        ClassScheduleRepository.OfflineSummaryProjection::getTotalReserved));
        Map<Integer, Long> upcomingCounts = ids.isEmpty() ? Map.of()
                : orderItemRepository.countUpcomingPaidReservations(ids, LocalDateTime.now()).stream()
                .collect(Collectors.toMap(OrderItemRepository.UpcomingReservationCount::getClassId,
                        OrderItemRepository.UpcomingReservationCount::getReservationCount));

        List<AdminClassResponse.ClassItem> classes = result.getContent().stream()
                .map(clazz -> new AdminClassResponse.ClassItem(
                        clazz.getClassId(), clazz.getTitle(), clazz.getThumbnailUrl(),
                        clazz.getClassType(), clazz.getTutor().getUser().getName(),
                        clazz.getCategory().getName(), clazz.getStatus(),
                        clazz.getClassType() == ClassType.OFFLINE
                                ? offlineCounts.getOrDefault(clazz.getClassId(), 0L)
                                : counts.getOrDefault(clazz.getClassId(), 0L),
                        upcomingCounts.getOrDefault(clazz.getClassId(), 0L)))
                .toList();
        List<AdminClassResponse.CategoryItem> categories = categoryRepository.findAll().stream()
                .map(category -> new AdminClassResponse.CategoryItem(category.getCategoryId(), category.getName()))
                .toList();
        return new AdminClassResponse(result.getTotalElements(), result.getTotalPages(), safePage, categories, classes);
    }

    @Transactional
    public void changeStatus(Integer classId, AdminClassStatusRequest request) {
        requireAdmin();
        ClassStatus from = request.fromStatus();
        ClassStatus to = request.toStatus();
        if (!canTransition(from, to)) {
            throw new InvalidStateException("전환할 수 없는 클래스 상태입니다.");
        }
        ClassEntity clazz = classEntityRepository.findById(classId)
                .orElseThrow(() -> new ResourceNotFoundException("클래스를 찾을 수 없습니다."));
        if (clazz.getStatus() != from) {
            throw new ResourceConflictException("클래스 상태가 변경되었습니다. 목록을 새로고침해 주세요.");
        }
        if (from == ClassStatus.STOPPED && !orderItemRepository.findPaidStoppedItems(classId).isEmpty()) {
            throw new InvalidStateException("환불이 완료되지 않은 예약이 있어 판매 상태를 다시 변경할 수 없습니다.");
        }
        if (classEntityRepository.changeStatus(classId, from, to) != 1) {
            throw new ResourceConflictException("클래스 상태가 변경되었습니다. 목록을 새로고침해 주세요.");
        }

        if (to == ClassStatus.STOPPED && clazz.getClassType() == ClassType.OFFLINE) {
            List<ClassSchedule> schedules = classScheduleRepository.findUpcomingSchedules(
                    classId, LocalDateTime.now(), List.of(ScheduleStatus.OPEN, ScheduleStatus.FULL));
            schedules.forEach(schedule -> schedule.setStatus(ScheduleStatus.CANCELED));
            eventPublisher.publishEvent(new AdminClassStoppedEvent(classId));
        }

        String notice = switch (to) {
            case HIDDEN -> from == ClassStatus.PENDING ? "클래스가 승인되었습니다." : "클래스가 비공개로 전환되었습니다.";
            case DRAFT -> "클래스 게시 신청이 반려되었습니다.";
            case PUBLISHED -> "클래스가 공개되었습니다.";
            case STOPPED -> "클래스 판매가 중지되었습니다.";
            default -> throw new InvalidStateException("전환할 수 없는 클래스 상태입니다.");
        };
        alarmService.send(clazz.getTutor().getUser(), AlarmType.CLASS, notice, "/instructor/classes");
    }

    private boolean canTransition(ClassStatus from, ClassStatus to) {
        return (from == ClassStatus.PENDING && (to == ClassStatus.HIDDEN || to == ClassStatus.DRAFT))
                || (from == ClassStatus.PUBLISHED && (to == ClassStatus.HIDDEN || to == ClassStatus.STOPPED))
                || (from == ClassStatus.HIDDEN && (to == ClassStatus.PUBLISHED || to == ClassStatus.STOPPED))
                || (from == ClassStatus.STOPPED && (to == ClassStatus.PUBLISHED || to == ClassStatus.HIDDEN));
    }

    private User requireAdmin() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            throw new AuthorizationFailureException("관리자만 이용할 수 있습니다.");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 계정입니다."));
        if (user.getRole() != UserRole.ADMIN || user.getStatus() != UserState.ACTIVE) {
            throw new AuthorizationFailureException("관리자만 이용할 수 있습니다.");
        }
        return user;
    }
}

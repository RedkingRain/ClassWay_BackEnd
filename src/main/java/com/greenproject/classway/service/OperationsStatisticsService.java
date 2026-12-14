package com.greenproject.classway.service;

import com.greenproject.classway.dto.OperationsStatisticsResponse;
import com.greenproject.classway.entity.ClassEntity;
import com.greenproject.classway.entity.ClassSchedule;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Refund;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.global.InquiryStatus;
import com.greenproject.classway.global.OrderItemStatus;
import com.greenproject.classway.global.PaymentStatus;
import com.greenproject.classway.global.TutorApprovalStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.repository.ClassEntityRepository;
import com.greenproject.classway.repository.ClassQnaRepository;
import com.greenproject.classway.repository.ClassScheduleRepository;
import com.greenproject.classway.repository.InquiryRepository;
import com.greenproject.classway.repository.OrderItemRepository;
import com.greenproject.classway.repository.PaymentRepository;
import com.greenproject.classway.repository.RefundRepository;
import com.greenproject.classway.repository.ReservationRepository;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class OperationsStatisticsService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final ReservationRepository reservations;
    private final OrderItemRepository orderItems;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final UserRepository users;
    private final TutorRepository tutors;
    private final InquiryRepository inquiries;
    private final ClassQnaRepository qnas;
    private final ClassScheduleRepository schedules;
    private final ClassEntityRepository classes;
    private final TutorProfileService tutorProfileService;

    @Transactional(readOnly = true)
    public OperationsStatisticsResponse admin(String period, Integer classId) {
        Period dates = period(period);
        if (classId != null && !classes.existsById(classId)) {
            throw new ResourceNotFoundException("클래스를 찾을 수 없습니다.");
        }
        Summary current = summarize(dates.from, dates.to, null, classId);
        Summary previous = summarize(dates.previousFrom(), dates.from, null, classId);
        List<Tutor> pendingApplications = tutors.findByApprovalStatusOrderByAppliedAtAsc(TutorApprovalStatus.PENDING)
                .stream().filter(tutor -> tutor.getUser().getStatus() == UserState.ACTIVE).toList();
        long pendingTutors = pendingApplications.size();
        var oldestTutor = pendingApplications.stream().findFirst();
        var waitingInquiry = inquiries.findFirstByStatusAndIsDeletedFalseOrderByCreatedAtAsc(InquiryStatus.WAITING);
        long waitingCount = inquiries.countGroupByStatus().stream()
                .filter(row -> row[0] == InquiryStatus.WAITING).mapToLong(row -> (Long) row[1]).sum();
        long refundsPending = orderItems.countCanceledScheduleRefundPending()
                + payments.countByFailReasonAndStatus("AUTO_CANCEL_RETRY_NEEDED", PaymentStatus.DONE);
        List<OperationsStatisticsResponse.Action> actions = List.of(
                new OperationsStatisticsResponse.Action("TUTOR", pendingTutors,
                        oldestTutor.map(t -> daysAgo(t.getAppliedAt(), "신청")).orElse(""), "/admin/tutors"),
                new OperationsStatisticsResponse.Action("INQUIRY", waitingCount,
                        waitingInquiry.map(i -> daysAgo(i.getCreatedAt(), "문의")).orElse(""), "/admin/inquiry"),
                new OperationsStatisticsResponse.Action("REFUND", refundsPending,
                        refundsPending > 0 ? "재시도가 필요합니다" : "", "/admin/payments"));
        long newMembers = users.countByStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                UserState.ACTIVE, dates.from.atStartOfDay(), dates.to.atStartOfDay());
        long previousMembers = users.countByStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                UserState.ACTIVE, dates.previousFrom().atStartOfDay(), dates.from.atStartOfDay());
        List<OperationsStatisticsResponse.Breakdown> members = List.of(
                new OperationsStatisticsResponse.Breakdown("수강생", users.countByStatusAndRole(UserState.ACTIVE, UserRole.STUDENT)),
                new OperationsStatisticsResponse.Breakdown("강사", users.countByStatusAndRole(UserState.ACTIVE, UserRole.TUTOR)),
                new OperationsStatisticsResponse.Breakdown("강사 승인 대기", pendingTutors),
                new OperationsStatisticsResponse.Breakdown("관리자", users.countByStatusAndRole(UserState.ACTIVE, UserRole.ADMIN)));
        List<OperationsStatisticsResponse.Breakdown> categories = current.categoryCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5).map(entry -> new OperationsStatisticsResponse.Breakdown(entry.getKey(), entry.getValue())).toList();
        return response(dates, current, previous,
                Map.of("reservations", metric(current.reservationCount, previous.reservationCount),
                        "revenue", metric(current.revenue, previous.revenue),
                        "newMembers", metric(newMembers, previousMembers),
                        "totalMembers", metric(users.countByStatus(UserState.ACTIVE), 0)),
                members, categories, List.of(), null, actions, List.of());
    }

    @Transactional(readOnly = true)
    public OperationsStatisticsResponse tutor(String period, Integer classId) {
        Tutor tutor = tutorProfileService.approvedTutor();
        Integer tutorId = tutor.getTutorId();
        if (classId != null) {
            ClassEntity clazz = classes.findById(classId)
                    .orElseThrow(() -> new ResourceNotFoundException("클래스를 찾을 수 없습니다."));
            if (!Objects.equals(clazz.getTutor().getTutorId(), tutorId)) {
                throw new InvalidStateException("본인 클래스만 조회할 수 있습니다.");
            }
        }
        Period dates = period(period);
        Summary current = summarize(dates.from, dates.to, tutorId, classId);
        Summary previous = summarize(dates.previousFrom(), dates.from, tutorId, classId);
        long classWaiting = qnas.countTutorWaitingQnas(tutorId, false);
        long lectureWaiting = qnas.countTutorWaitingQnas(tutorId, true);
        List<OperationsStatisticsResponse.Action> actions = List.of(
                new OperationsStatisticsResponse.Action("INQUIRY", classWaiting + lectureWaiting,
                        "클래스 Q&A · 강의 질문", "/instructor/profile/inquiries"));
        List<OperationsStatisticsResponse.Upcoming> upcoming = schedules.findNextTutorSchedules(tutorId,
                        LocalDateTime.now(KST), PageRequest.of(0, 3)).stream()
                .map(schedule -> new OperationsStatisticsResponse.Upcoming(schedule.getClazz().getClassId(),
                        schedule.getClazz().getTitle(), schedule.getStartAt(),
                        Objects.requireNonNullElse(schedule.getReservedCount(), 0), schedule.getCapacity()))
                .toList();
        List<OperationsStatisticsResponse.ClassRow> classRows = current.classTotals.values().stream()
                .sorted(Comparator.comparingLong((ClassTotals row) -> row.reservations).reversed()
                        .thenComparing(row -> row.clazz.getClassId()))
                .map(row -> new OperationsStatisticsResponse.ClassRow(row.clazz.getClassId(), row.clazz.getTitle(),
                        row.clazz.getClassType().name(), row.reservations, row.learners, row.revenue)).toList();
        return response(dates, current, previous,
                Map.of("reservations", metric(current.reservationCount, previous.reservationCount),
                        "learners", metric(current.learners, previous.learners),
                        "revenue", metric(current.revenue, previous.revenue)),
                List.of(), List.of(), classRows, tutorId, actions, upcoming);
    }

    private OperationsStatisticsResponse response(Period dates, Summary current, Summary previous,
                                                    Map<String, OperationsStatisticsResponse.Metric> metrics,
                                                    List<OperationsStatisticsResponse.Breakdown> members,
                                                    List<OperationsStatisticsResponse.Breakdown> categories,
                                                    List<OperationsStatisticsResponse.ClassRow> classes,
                                                    Integer tutorId,
                                                    List<OperationsStatisticsResponse.Action> actions,
                                                    List<OperationsStatisticsResponse.Upcoming> upcoming) {
        List<OperationsStatisticsResponse.Day> chart = new ArrayList<>();
        for (LocalDate day = dates.from; day.isBefore(dates.to); day = day.plusDays(1)) {
            chart.add(new OperationsStatisticsResponse.Day(day,
                    current.dailyReservations.getOrDefault(day, 0L), current.dailyRevenue.getOrDefault(day, 0L)));
        }
        List<OperationsStatisticsResponse.ClassOption> options = this.classes.findStatisticsClassOptions(tutorId)
                .stream().map(item -> new OperationsStatisticsResponse.ClassOption(item.getClassId(), item.getTitle()))
                .toList();
        return new OperationsStatisticsResponse(dates.from, dates.to.minusDays(1), metrics, chart,
                members, categories, classes, options, actions, upcoming);
    }

    private OperationsStatisticsResponse.Metric metric(long value, long previous) {
        return new OperationsStatisticsResponse.Metric(value, previous);
    }

    private Summary summarize(LocalDate from, LocalDate to, Integer tutorId, Integer classId) {
        Summary summary = new Summary();
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.atStartOfDay();
        for (Reservation reservation : reservations.findForStatistics(start, end)) {
            ClassEntity clazz = reservation.getClazz();
            if (!matches(clazz, tutorId, classId)) continue;
            summary.reservationCount++;
            long quantity = Objects.requireNonNullElse(reservation.getOrderItem().getQuantity(), 1);
            summary.learners += quantity;
            summary.dailyReservations.merge(reservation.getReservedAt().toLocalDate(), 1L, Long::sum);
            summary.categoryCounts.merge(clazz.getCategory().getName(), 1L, Long::sum);
            ClassTotals row = summary.classTotals.computeIfAbsent(clazz.getClassId(), id -> new ClassTotals(clazz));
            row.reservations++;
            row.learners += quantity;
        }
        for (Object[] paid : orderItems.findPaidForStatistics(start, end)) {
            OrderItem item = (OrderItem) paid[0];
            ClassEntity clazz = item.getClazz();
            if (!matches(clazz, tutorId, classId)
                    || (item.getStatus() != OrderItemStatus.PAID && item.getStatus() != OrderItemStatus.REFUNDED)) continue;
            long amount = item.getFinalItemPrice() == null
                    ? (long) item.getPrice() * item.getQuantity() : item.getFinalItemPrice();
            summary.revenue += amount;
            summary.dailyRevenue.merge(((LocalDateTime) paid[1]).toLocalDate(), amount, Long::sum);
            summary.classTotals.computeIfAbsent(clazz.getClassId(), id -> new ClassTotals(clazz)).revenue += amount;
        }
        for (Refund refund : refunds.findCompletedForStatistics(start, end)) {
            ClassEntity clazz = refund.getOrderItem().getClazz();
            if (!matches(clazz, tutorId, classId)) continue;
            long amount = Objects.requireNonNullElse(refund.getRefundAmount(), 0);
            summary.revenue -= amount;
            summary.dailyRevenue.merge(refund.getProcessedAt().toLocalDate(), -amount, Long::sum);
            summary.classTotals.computeIfAbsent(clazz.getClassId(), id -> new ClassTotals(clazz)).revenue -= amount;
        }
        return summary;
    }

    private boolean matches(ClassEntity clazz, Integer tutorId, Integer classId) {
        return (tutorId == null || Objects.equals(tutorId, clazz.getTutor().getTutorId()))
                && (classId == null || Objects.equals(classId, clazz.getClassId()));
    }

    private Period period(String value) {
        LocalDate to = LocalDate.now(KST).plusDays(1);
        LocalDate from = switch (value) {
            case "WEEK" -> to.minusDays(7);
            case "MONTH" -> to.minusMonths(1);
            case "QUARTER" -> to.minusMonths(3);
            case "YEAR" -> to.minusYears(1);
            default -> throw new InvalidStateException("올바르지 않은 조회 기간입니다.");
        };
        return new Period(from, to);
    }

    private String daysAgo(LocalDateTime time, String item) {
        if (time == null) return "";
        return "가장 오래된 " + item + " " + Math.max(0, ChronoUnit.DAYS.between(time.toLocalDate(), LocalDate.now(KST))) + "일 전";
    }

    private record Period(LocalDate from, LocalDate to) {
        LocalDate previousFrom() { return from.minusDays(ChronoUnit.DAYS.between(from, to)); }
    }

    private static class Summary {
        long reservationCount;
        long learners;
        long revenue;
        final Map<LocalDate, Long> dailyReservations = new HashMap<>();
        final Map<LocalDate, Long> dailyRevenue = new HashMap<>();
        final Map<String, Long> categoryCounts = new HashMap<>();
        final Map<Integer, ClassTotals> classTotals = new HashMap<>();
    }

    private static class ClassTotals {
        final ClassEntity clazz;
        long reservations;
        long learners;
        long revenue;
        ClassTotals(ClassEntity clazz) { this.clazz = clazz; }
    }
}

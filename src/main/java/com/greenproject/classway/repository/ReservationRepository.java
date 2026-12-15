package com.greenproject.classway.repository;

import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Reservation;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ReservationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReservationRepository extends JpaRepository<Reservation, Integer> {
    @Query("""
            SELECT r FROM Reservation r JOIN FETCH r.orderItem oi
            JOIN FETCH r.clazz c JOIN FETCH c.tutor JOIN FETCH c.category
            WHERE r.reservedAt >= :from AND r.reservedAt < :to
              AND r.status <> com.greenproject.classway.global.ReservationStatus.CANCELED
            """)
    List<Reservation> findForStatistics(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT COUNT(r) FROM Reservation r WHERE r.user.id = :userId AND r.clazz.classType = com.greenproject.classway.global.ClassType.OFFLINE AND r.status = com.greenproject.classway.global.ReservationStatus.RESERVED AND r.schedule.startAt > :now")
    long countUpcomingOfflineReservations(@Param("userId") Integer userId, @Param("now") LocalDateTime now);

    @Query("""
            SELECT r FROM Reservation r
            JOIN FETCH r.user u
            JOIN FETCH r.orderItem oi
            LEFT JOIN r.schedule s
            WHERE r.clazz.classId = :classId
              AND (:scheduleId IS NULL OR s.scheduleId = :scheduleId)
              AND (:status IS NULL OR r.status = :status)
              AND (:name IS NULL OR LOWER(u.name) LIKE CONCAT('%', LOWER(:name), '%'))
            ORDER BY r.reservedAt DESC, r.reservationId DESC
            """)
    List<Reservation> findTutorStudents(@Param("classId") Integer classId,
                                        @Param("scheduleId") Integer scheduleId,
                                        @Param("status") ReservationStatus status,
                                        @Param("name") String name);

    // 수강생 수: 예약 확정(RESERVED) , 수업 완료(COMPLETED) 건수
    long countByClazz_ClassIdAndStatusIn(Integer classId, List<ReservationStatus> statuses);
    // 이 회원이 이 클래스를 수강 중인지 (로그인 토큰의 이메일로 확인)
    boolean existsByUser_EmailAndClazz_ClassIdAndStatus(String email, Integer classId, ReservationStatus status);

    // 학습 페이지 입장 권한: 들어올 수 있는 상태의 예약 수 (0이면 권한 없음)
    @Query("""
            SELECT COUNT(r)
            FROM Reservation r
            WHERE r.user.id = :userId
              AND r.clazz.classId = :classId
              AND r.status IN :statuses
            """)
    long countStudyReservation(@Param("userId") Integer userId,
                               @Param("classId") Integer classId,
                               @Param("statuses") List<ReservationStatus> statuses);

    // 오프라인 상단 일시: 내 예약 회차 중 앞으로 남은 가장 가까운 것 (pageable로 1개만)
    @Query("""
            SELECT r.schedule.startAt
            FROM Reservation r
            WHERE r.user.id = :userId
              AND r.clazz.classId = :classId
              AND r.status IN :statuses
              AND r.schedule.startAt >= :now
            ORDER BY r.schedule.startAt ASC
            """)
    List<LocalDateTime> findNextScheduleStartAt(@Param("userId") Integer userId,
                                                @Param("classId") Integer classId,
                                                @Param("statuses") List<ReservationStatus> statuses,
                                                @Param("now") LocalDateTime now,
                                                Pageable pageable);

    // 최근 예약 많은 클래스 번호 (취소 제외, 공개 클래스만, 예약 수 같으면 최신 등록순)
    // 몇 개까지 꺼낼지는 pageable로 정함 (TOP 10 → PageRequest.of(0, 10))
    @Query("""
            SELECT r.clazz.classId
            FROM Reservation r
            WHERE r.reservedAt >= :since
              AND r.status <> :canceled
              AND r.clazz.status = :published
            GROUP BY r.clazz.classId
            ORDER BY COUNT(r) DESC, r.clazz.classId DESC
            """)
    List<Integer> findPopularClassIds(@Param("since") LocalDateTime since,
                                      @Param("canceled") ReservationStatus canceled,
                                      @Param("published") ClassStatus published,
                                      Pageable pageable);

    // 온라인 수강생 수 집계용 프로젝션 인터페이스
    interface ReservationCountProjection {
        Integer getClassId();
        Long getStudentCount();
    }

    // 여러 클래스의 유효 수강생 수를 한 번에 조회
    @Query("""
            SELECT r.clazz.classId AS classId, COUNT(r) AS studentCount
            FROM Reservation r
            WHERE r.clazz.classId IN :classIds
              AND r.status IN :statuses
            GROUP BY r.clazz.classId
            """)
    List<ReservationCountProjection> countReservationsByClassIds(
            @Param("classIds") List<Integer> classIds,
            @Param("statuses") List<ReservationStatus> statuses
    );

    Optional<Reservation> findByOrderItem(OrderItem orderItem);

    // 취소·환불 신청 화면에서 주문 항목별 수강 시작 여부 일괄 조회 (N+1 방지)
    List<Reservation> findByOrderItemIn(Collection<OrderItem> orderItems);

    // 마이페이지 예약·수강 내역 목록 조회 (상태 탭 필터 + 4건 페이징)
    @Query(value = """
            SELECT r
            FROM Reservation r
            JOIN FETCH r.clazz c
            LEFT JOIN FETCH r.schedule s
            JOIN FETCH r.orderItem oi
            JOIN FETCH oi.order o
            WHERE r.user.id = :userId
              AND r.status IN :targetStatuses
              AND (
                   :filter = 'ALL'
                OR (:filter = 'UPCOMING' AND (
                        (c.classType = com.greenproject.classway.global.ClassType.OFFLINE
                         AND r.status <> com.greenproject.classway.global.ReservationStatus.EXPIRED
                         AND s IS NOT NULL AND s.startAt > :now)
                     OR (c.classType = com.greenproject.classway.global.ClassType.ONLINE
                         AND r.status <> com.greenproject.classway.global.ReservationStatus.EXPIRED
                         AND r.firstWatchedAt IS NULL)
                ))
                OR (:filter = 'RUNNING' AND (
                        c.classType = com.greenproject.classway.global.ClassType.ONLINE
                    AND r.status <> com.greenproject.classway.global.ReservationStatus.EXPIRED
                    AND r.firstWatchedAt IS NOT NULL
                ))
                OR (:filter = 'COMPLETED' AND (
                        (c.classType = com.greenproject.classway.global.ClassType.OFFLINE
                         AND (s IS NULL OR s.startAt <= :now))
                     OR (c.classType = com.greenproject.classway.global.ClassType.ONLINE
                         AND r.status = com.greenproject.classway.global.ReservationStatus.EXPIRED)
                ))
              )
            ORDER BY r.reservedAt DESC, r.reservationId DESC
            """,
            countQuery = """
            SELECT COUNT(r)
            FROM Reservation r
            JOIN r.clazz c
            LEFT JOIN r.schedule s
            WHERE r.user.id = :userId
              AND r.status IN :targetStatuses
              AND (
                   :filter = 'ALL'
                OR (:filter = 'UPCOMING' AND (
                        (c.classType = com.greenproject.classway.global.ClassType.OFFLINE
                         AND r.status <> com.greenproject.classway.global.ReservationStatus.EXPIRED
                         AND s IS NOT NULL AND s.startAt > :now)
                     OR (c.classType = com.greenproject.classway.global.ClassType.ONLINE
                         AND r.status <> com.greenproject.classway.global.ReservationStatus.EXPIRED
                         AND r.firstWatchedAt IS NULL)
                ))
                OR (:filter = 'RUNNING' AND (
                        c.classType = com.greenproject.classway.global.ClassType.ONLINE
                    AND r.status <> com.greenproject.classway.global.ReservationStatus.EXPIRED
                    AND r.firstWatchedAt IS NOT NULL
                ))
                OR (:filter = 'COMPLETED' AND (
                        (c.classType = com.greenproject.classway.global.ClassType.OFFLINE
                         AND (s IS NULL OR s.startAt <= :now))
                     OR (c.classType = com.greenproject.classway.global.ClassType.ONLINE
                         AND r.status = com.greenproject.classway.global.ReservationStatus.EXPIRED)
                ))
              )
            """)
    Page<Reservation> findMyReservations(
            @Param("userId") Integer userId,
            @Param("targetStatuses") List<ReservationStatus> targetStatuses,
            @Param("filter") String filter,
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    // 같은 클래스 예약이 여러 건이어도 회원당 한 번만 받도록 DISTINCT
    @Query("""
            SELECT DISTINCT r.user.id
            FROM Reservation r
            WHERE r.clazz.classId = :classId
              AND r.status IN :statuses
              AND r.user.classContentAlarm = true
            """)
    List<Integer> findClassContentAlarmUserIds(@Param("classId") Integer classId,
                                               @Param("statuses") List<ReservationStatus> statuses);

    // 알림 제목에 클래스 제목과 시작 시각을 써서 회원, 클래스, 일정을 같이 꺼냄 (N+1 방지)
    @Query("""
            SELECT r FROM Reservation r
            JOIN FETCH r.user u
            JOIN FETCH r.clazz c
            JOIN FETCH r.schedule s
            WHERE r.status = com.greenproject.classway.global.ReservationStatus.RESERVED
              AND c.classType = com.greenproject.classway.global.ClassType.OFFLINE
              AND s.status IN (com.greenproject.classway.global.ScheduleStatus.OPEN,
                               com.greenproject.classway.global.ScheduleStatus.FULL)
              AND s.startAt >= :from
              AND s.startAt < :to
              AND u.offlineClassAlarm = true
            """)
    List<Reservation> findOfflineClassAlarmTargets(@Param("from") LocalDateTime from,
                                                   @Param("to") LocalDateTime to);

    @Modifying
    @Query("""
            UPDATE Reservation r
               SET r.firstWatchedAt = :now
             WHERE r.user.id = :userId
               AND r.clazz.classId = :classId
               AND r.status = com.greenproject.classway.global.ReservationStatus.RESERVED
               AND r.firstWatchedAt IS NULL
            """)
    int markFirstWatchedIfNull(@Param("userId") Integer userId,
                               @Param("classId") Integer classId,
                               @Param("now") LocalDateTime now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Reservation r WHERE r.reservationId = :reservationId")
    Optional<Reservation> findByIdWithLock(@Param("reservationId") Integer reservationId);
}

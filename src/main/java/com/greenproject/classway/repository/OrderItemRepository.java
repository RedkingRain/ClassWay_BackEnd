package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.global.OrderItemStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface OrderItemRepository extends JpaRepository<OrderItem, Integer> {
    @Query("""
            SELECT oi, p.approvedAt FROM OrderItem oi
            JOIN FETCH oi.clazz c JOIN FETCH c.tutor JOIN FETCH c.category
            JOIN FETCH oi.order
            JOIN Payment p ON p.order = oi.order
            WHERE p.approvedAt >= :from AND p.approvedAt < :to
              AND p.status IN (com.greenproject.classway.global.PaymentStatus.DONE,
                               com.greenproject.classway.global.PaymentStatus.PARTIAL_CANCELED,
                               com.greenproject.classway.global.PaymentStatus.CANCELED)
              AND oi.status IN (com.greenproject.classway.global.OrderItemStatus.PAID,
                                com.greenproject.classway.global.OrderItemStatus.REFUNDED)
            """)
    List<Object[]> findPaidForStatistics(@Param("from") java.time.LocalDateTime from,
                                        @Param("to") java.time.LocalDateTime to);

    @Query("""
            SELECT COUNT(oi) FROM OrderItem oi JOIN oi.schedule s
            WHERE oi.status = com.greenproject.classway.global.OrderItemStatus.PAID
              AND s.status = com.greenproject.classway.global.ScheduleStatus.CANCELED
            """)
    long countCanceledScheduleRefundPending();

    boolean existsBySchedule_ScheduleId(Integer scheduleId);

    boolean existsByOrderAndSchedule_StartAtLessThanEqual(Order order, java.time.LocalDateTime now);

    interface UpcomingReservationCount {
        Integer getClassId();
        Long getReservationCount();
    }

    @Query("""
            SELECT oi.clazz.classId AS classId, COUNT(oi) AS reservationCount
            FROM OrderItem oi JOIN oi.schedule s
            WHERE oi.clazz.classId IN :classIds
              AND oi.status = com.greenproject.classway.global.OrderItemStatus.PAID
              AND s.startAt > :now
              AND s.status IN (com.greenproject.classway.global.ScheduleStatus.OPEN,
                               com.greenproject.classway.global.ScheduleStatus.FULL,
                               com.greenproject.classway.global.ScheduleStatus.CANCELED)
            GROUP BY oi.clazz.classId
            """)
    List<UpcomingReservationCount> countUpcomingPaidReservations(@Param("classIds") List<Integer> classIds,
                                                                  @Param("now") java.time.LocalDateTime now);
    @Query("""
            SELECT oi FROM OrderItem oi
            JOIN FETCH oi.order o
            JOIN FETCH o.user
            JOIN FETCH oi.schedule s
            WHERE oi.status = com.greenproject.classway.global.OrderItemStatus.PAID
              AND s.status = com.greenproject.classway.global.ScheduleStatus.CANCELED
              AND (:classId IS NULL OR oi.clazz.classId = :classId)
              AND (:scheduleId IS NULL OR s.scheduleId = :scheduleId)
            ORDER BY oi.orderItemId
            """)
    List<OrderItem> findPaidCanceledItems(@Param("classId") Integer classId,
                                          @Param("scheduleId") Integer scheduleId);

    default List<OrderItem> findPaidStoppedItems(Integer classId) {
        return findPaidCanceledItems(classId, null);
    }

    void deleteByOrderIn(List<Order> orders);
    List<OrderItem> findByOrder(Order order);

    // 결제 내역 목록 조회 시 주문별 대표 상품명 및 썸네일 일괄 조회 (N+1 방지)
    List<OrderItem> findByOrderIn(Collection<Order> orders);

    // 관리자 목록 조회: 주문별 첫 번째 대표 클래스명 기준 일관성을 위해 orderItemId 오름차순 정렬
    List<OrderItem> findByOrderInOrderByOrderItemIdAsc(Collection<Order> orders);

    // 관리자 상세 조회: N+1 방지를 위해 clazz, schedule 일괄 Fetch Join
    @Query("""
            SELECT oi FROM OrderItem oi
            JOIN FETCH oi.clazz c
            LEFT JOIN FETCH oi.schedule s
            WHERE oi.order = :order
            ORDER BY oi.orderItemId ASC
            """)
    List<OrderItem> findByOrderWithClassAndSchedule(@Param("order") Order order);

    // 상세 주문 내역 화면: PAID 상태인 주문 항목만 4건씩 페이징 조회
    Page<OrderItem> findByOrderAndStatusOrderByOrderItemIdAsc(Order order, OrderItemStatus status, Pageable pageable);

    @Query(value = """
        SELECT COALESCE(SUM(oi.quantity), 0)
        FROM order_items oi
        JOIN orders o ON oi.order_id = o.order_id
        WHERE oi.schedule_id = :scheduleId
          AND (
            oi.status = 'PAID'
            OR (oi.status = 'PENDING' AND o.expires_at > NOW())
          )
    """, nativeQuery = true)
    int countReservedCapacity(@Param("scheduleId") Integer scheduleId);
}

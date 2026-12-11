package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Integer> {
    List<Order> findByUserAndStatus(User user, OrderStatus status);
    Optional<Order> findByOrderNo(String orderNo);
    List<Order> findByStatusAndExpiresAtBefore(OrderStatus status, LocalDateTime now);

    // 주문 번호 기준 비관적 락(PESSIMISTIC_WRITE / SELECT FOR UPDATE)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.orderNo = :orderNo")
    Optional<Order> findByOrderNoWithLock(@Param("orderNo") String orderNo);

    // DB 서버 시간(CURRENT_TIMESTAMP) 기준으로 10분 만료된 주문 목록 조회
    @Query("SELECT o FROM Order o WHERE o.status = :status AND o.expiresAt < CURRENT_TIMESTAMP")
    List<Order> findExpiredOrdersByDbTime(@Param("status") OrderStatus status);

    // DB 서버 시간 기준으로 해당 주문의 만료 여부 단건 판별
    @Query("SELECT CASE WHEN (o.expiresAt < CURRENT_TIMESTAMP) THEN true ELSE false END FROM Order o WHERE o.orderNo = :orderNo")
    boolean isOrderExpiredByDbTime(@Param("orderNo") String orderNo);

    // 마이페이지 결제 내역 목록 조회 (미결제/이탈 주문 제외, 기간 및 상태 필터링, 8건 페이징)
    @Query("""
            SELECT o FROM Order o
            WHERE o.user = :user
              AND o.status IN :statuses
              AND o.orderedAt >= :from
              AND o.orderedAt < :toExclusive
            ORDER BY o.orderedAt DESC
            """)
    Page<Order> findMyOrders(
            @Param("user") User user,
            @Param("statuses") Collection<OrderStatus> statuses,
            @Param("from") LocalDateTime from,
            @Param("toExclusive") LocalDateTime toExclusive,
            Pageable pageable
    );

    // 외부 HTTP 호출 전 트랜잭션 밖에서 소유자 이메일을 검증하기 위한 Fetch Join 조회
    @Query("SELECT o FROM Order o JOIN FETCH o.user WHERE o.orderNo = :orderNo")
    Optional<Order> findByOrderNoWithUser(@Param("orderNo") String orderNo);

    // 관리자 결제·환불 목록 조회 (전체 상태 포함, status/keyword 필터, 최신 주문일시 내림차순)
    @Query(
        value = """
                SELECT o FROM Order o
                JOIN FETCH o.user u
                WHERE (:status IS NULL OR o.status = :status)
                  AND (:keyword IS NULL OR o.orderNo LIKE CONCAT('%', :keyword, '%'))
                ORDER BY o.orderedAt DESC
                """,
        countQuery = """
                SELECT COUNT(o) FROM Order o
                WHERE (:status IS NULL OR o.status = :status)
                  AND (:keyword IS NULL OR o.orderNo LIKE CONCAT('%', :keyword, '%'))
                """
    )
    Page<Order> findAdminOrders(
            @Param("status") OrderStatus status,
            @Param("keyword") String keyword,
            Pageable pageable
    );
}

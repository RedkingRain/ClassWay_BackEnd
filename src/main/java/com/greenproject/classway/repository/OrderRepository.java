package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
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
}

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
    void deleteByOrderIn(List<Order> orders);
    List<OrderItem> findByOrder(Order order);

    // 결제 내역 목록 조회 시 주문별 대표 상품명 및 썸네일 일괄 조회 (N+1 방지)
    List<OrderItem> findByOrderIn(Collection<Order> orders);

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

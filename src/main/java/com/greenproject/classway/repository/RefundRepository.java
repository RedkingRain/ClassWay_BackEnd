package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.OrderItem;
import com.greenproject.classway.entity.Refund;
import com.greenproject.classway.global.RefundStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface RefundRepository extends JpaRepository<Refund, Integer> {
    List<Refund> findByOrderItemIn(Collection<OrderItem> orderItems);

    // 결제 내역 목록 조회 시 주문별 최근 환불 완료 일시 추출용 일괄 조회
    List<Refund> findByOrderItemInAndStatusOrderByProcessedAtDesc(
            Collection<OrderItem> orderItems,
            RefundStatus status
    );

    // 상세 주문 내역 화면: 취소·환불 완료 이력 3건씩 페이징 조회 (JOIN FETCH용 countQuery 명시)
    @Query(
        value = """
                SELECT r FROM Refund r
                JOIN FETCH r.orderItem oi
                WHERE oi.order = :order
                  AND r.status = :status
                ORDER BY r.processedAt DESC
                """,
        countQuery = """
                SELECT COUNT(r) FROM Refund r
                WHERE r.orderItem.order = :order
                  AND r.status = :status
                """
    )
    Page<Refund> findCompletedRefundsByOrder(
            @Param("order") Order order,
            @Param("status") RefundStatus status,
            Pageable pageable
    );
}

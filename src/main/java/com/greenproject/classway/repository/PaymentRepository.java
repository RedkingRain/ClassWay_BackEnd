package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Order;
import com.greenproject.classway.entity.Payment;
import com.greenproject.classway.global.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Integer> {
    void deleteByOrderInAndStatus(List<Order> orders, PaymentStatus status);
    Optional<Payment> findByOrder(Order order);
    List<Payment> findByOrderIn(Collection<Order> orders);
    List<Payment> findByStatus(PaymentStatus status);

    @Query("SELECT p FROM Payment p JOIN FETCH p.order WHERE p.status = :status")
    List<Payment> findByStatusWithOrder(@Param("status") PaymentStatus status);

    List<Payment> findByFailReason(String failReason);
    long countByFailReasonAndStatus(String failReason, PaymentStatus status);
}

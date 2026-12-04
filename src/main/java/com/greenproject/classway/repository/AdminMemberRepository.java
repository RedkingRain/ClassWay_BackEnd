package com.greenproject.classway.repository;

import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import com.greenproject.classway.global.ReservationStatus;
import com.greenproject.classway.global.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AdminMemberRepository extends JpaRepository<User, Integer> {
    @Query("""
            SELECT u FROM User u
            WHERE (:role IS NULL OR u.role = :role)
              AND (:status IS NULL OR u.status = :status)
              AND (:keyword = '' OR LOWER(u.name) LIKE CONCAT('%', :keyword, '%')
                   OR LOWER(u.email) LIKE CONCAT('%', :keyword, '%')
                   OR LOWER(u.nickname) LIKE CONCAT('%', :keyword, '%')
                   OR u.phone LIKE CONCAT('%', :keyword, '%'))
            """)
    Page<User> search(@Param("keyword") String keyword,
                      @Param("role") UserRole role,
                      @Param("status") UserState status,
                      Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :userId")
    Optional<User> findByIdForUpdate(@Param("userId") Integer userId);

    @Query("SELECT COUNT(r) FROM Reservation r WHERE r.user.id = :userId")
    long countReservations(@Param("userId") Integer userId);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.user.id = :userId")
    long countOrders(@Param("userId") Integer userId);

    @Query("SELECT COUNT(r) FROM Reservation r WHERE r.user.id = :userId AND r.status = :status")
    long countReservationsByStatus(@Param("userId") Integer userId,
                                   @Param("status") ReservationStatus status);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.user.id = :userId AND o.status = :status")
    long countOrdersByStatus(@Param("userId") Integer userId,
                             @Param("status") OrderStatus status);

    @Query("SELECT COUNT(c) FROM ClassEntity c WHERE c.tutor.user.id = :userId")
    long countTutorClasses(@Param("userId") Integer userId);

    @Query("SELECT COUNT(c) FROM ClassEntity c WHERE c.tutor.user.id = :userId AND c.status = :status")
    long countTutorClassesByStatus(@Param("userId") Integer userId, @Param("status") ClassStatus status);
}

package com.greenproject.classway.repository;

import com.greenproject.classway.entity.EmailVerification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Integer> {
    Optional<EmailVerification> findTopByEmailOrderByCreatedAtDesc(String email);
    Optional<EmailVerification> findTopByEmailOrderByIdDesc(String email);

    @Modifying
    @Query("DELETE FROM EmailVerification v WHERE v.id = :id")
    int deleteCode(@Param("id") Integer id);

    @Modifying
    @Query("DELETE FROM EmailVerification v WHERE v.email = :email AND v.id < :id")
    void deleteOlderCodes(@Param("email") String email, @Param("id") Integer id);
}

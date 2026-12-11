package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Inquiry;
import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.InquiryStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface InquiryRepository extends JpaRepository<Inquiry, Integer> {
    Optional<Inquiry> findFirstByStatusAndIsDeletedFalseOrderByCreatedAtAsc(InquiryStatus status);

    // 삭제되지 않은 문의의 상태별 건수 조회 (전체/답변 대기/답변 완료)
    @Query("SELECT i.status, COUNT(i) FROM Inquiry i WHERE i.isDeleted = false GROUP BY i.status")
    List<Object[]> countGroupByStatus();

    // 관리자 문의 목록 조회: is_deleted = false, 상태 필터(null이면 전체), WAITING 우선 + 최신순
    @Query(
        value = "SELECT i FROM Inquiry i JOIN FETCH i.user u " +
                "WHERE i.isDeleted = false " +
                "AND (:status IS NULL OR i.status = :status) " +
                "ORDER BY CASE WHEN i.status = com.greenproject.classway.global.InquiryStatus.WAITING THEN 0 ELSE 1 END ASC, " +
                "i.createdAt DESC, i.inquiryId DESC",
        countQuery = "SELECT COUNT(i) FROM Inquiry i " +
                     "WHERE i.isDeleted = false " +
                     "AND (:status IS NULL OR i.status = :status)"
    )
    Page<Inquiry> findAdminInquiries(@Param("status") InquiryStatus status, Pageable pageable);

    // 작성자 정보 포함 단건 조회 (답변 등록/수정 검증용)
    @Query("SELECT i FROM Inquiry i JOIN FETCH i.user u WHERE i.inquiryId = :inquiryId")
    Optional<Inquiry> findByIdWithUser(@Param("inquiryId") Integer inquiryId);

    // 답변 등록 (동시성 방어: 삭제되지 않았고 WAITING 상태일 때만 UPDATE)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Inquiry i " +
           "SET i.answer = :answer, " +
           "    i.answeredBy = :admin, " +
           "    i.answeredAt = :now, " +
           "    i.status = com.greenproject.classway.global.InquiryStatus.ANSWERED " +
           "WHERE i.inquiryId = :inquiryId " +
           "  AND i.isDeleted = false " +
           "  AND i.status = com.greenproject.classway.global.InquiryStatus.WAITING")
    int insertAnswerIfWaiting(
            @Param("inquiryId") Integer inquiryId,
            @Param("answer") String answer,
            @Param("admin") User admin,
            @Param("now") LocalDateTime now
    );

    // 답변 수정 (동시성 방어: 삭제되지 않았고 ANSWERED 상태일 때만 UPDATE)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Inquiry i " +
           "SET i.answer = :answer, " +
           "    i.answeredBy = :admin, " +
           "    i.answeredAt = :now " +
           "WHERE i.inquiryId = :inquiryId " +
           "  AND i.isDeleted = false " +
           "  AND i.status = com.greenproject.classway.global.InquiryStatus.ANSWERED")
    int updateAnswerIfAnswered(
            @Param("inquiryId") Integer inquiryId,
            @Param("answer") String answer,
            @Param("admin") User admin,
            @Param("now") LocalDateTime now
    );
}

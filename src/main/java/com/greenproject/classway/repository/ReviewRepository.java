package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Review;
import com.greenproject.classway.global.ClassStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ReviewRepository extends JpaRepository<Review, Integer> {
    // 클래스의 보이는 수강평만 페이지 단위로 (관리자 숨김, 작성자 삭제 제외)
    // 수강평 -> 예약 -> 클래스 번호로 찾기
    // @EntityGraph: 예약, 작성자, 수업 일정을 같이 가져와서 N+1 방지
    @EntityGraph(attributePaths = {"reservation", "reservation.user", "reservation.schedule"})
    Page<Review> findByReservation_Clazz_ClassIdAndIsHiddenFalseAndIsDeletedFalse(Integer classId, Pageable pageable);

    // 작성 시각이 같아도 새로고침마다 순서가 바뀌지 않게 번호로 한 번 더 정렬
    @Query("""
            SELECT rv FROM Review rv
            JOIN rv.reservation rs
            JOIN rs.clazz c
            WHERE rv.rating = :rating
              AND rv.isHidden = false
              AND rv.isDeleted = false
              AND c.status = :status
            ORDER BY rv.createdAt DESC, rv.reservationId DESC
            """)
    List<Review> findMainReviews(@Param("rating") Byte rating,
                                 @Param("status") ClassStatus status,
                                 Pageable pageable);

    // 예약 ID 목록 중 후기 레코드가 존재하는 ID 일괄 조회 (삭제된 후기도 재작성 불가하므로 isDeleted 무관)
    @Query("SELECT rv.reservationId FROM Review rv WHERE rv.reservationId IN :reservationIds")
    List<Integer> findExistingReservationIds(@Param("reservationIds") List<Integer> reservationIds);

    @EntityGraph(attributePaths = {"reservation", "reservation.clazz"})
    @Query(value = """
            SELECT rv FROM Review rv WHERE rv.reservation.user.id = :userId AND rv.isDeleted = false
            """, countQuery = """
            SELECT COUNT(rv) FROM Review rv WHERE rv.reservation.user.id = :userId AND rv.isDeleted = false
            """)
    Page<Review> findMyReviews(@Param("userId") Integer userId, Pageable pageable);

    @Query("""
            SELECT COUNT(rv), AVG(rv.rating) FROM Review rv
            WHERE rv.reservation.clazz.classId = :classId
              AND rv.isHidden = false AND rv.isDeleted = false
            """)
    List<Object[]> summarizeVisibleReviews(@Param("classId") Integer classId);
}

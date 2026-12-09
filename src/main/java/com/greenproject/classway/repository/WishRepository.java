package com.greenproject.classway.repository;

import com.greenproject.classway.entity.Wish;
import com.greenproject.classway.entity.WishId;
import com.greenproject.classway.global.ClassStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;

public interface WishRepository extends JpaRepository<Wish, WishId> {
    @EntityGraph(attributePaths = {"clazz", "clazz.category"})
    @Query(value = "SELECT w FROM Wish w WHERE w.user.id = :userId AND w.clazz.status = :status ORDER BY w.createdAt DESC, w.id.classId DESC",
            countQuery = "SELECT COUNT(w) FROM Wish w WHERE w.user.id = :userId AND w.clazz.status = :status")
    Page<Wish> findMyWishes(@Param("userId") Integer userId,
                            @Param("status") ClassStatus status, Pageable pageable);

    // 로그인한 사람이 이 클래스를 찜했는지 (상세 화면 하트 색)
    @Query("""
            SELECT CASE WHEN COUNT(w) > 0 THEN true ELSE false END
            FROM Wish w
            WHERE w.user.email = :email
              AND w.clazz.classId = :classId
            """)
    boolean existsWish(@Param("email") String email, @Param("classId") Integer classId);
}

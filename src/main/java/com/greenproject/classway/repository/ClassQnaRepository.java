package com.greenproject.classway.repository;

import com.greenproject.classway.entity.ClassQna;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface ClassQnaRepository extends JpaRepository<ClassQna, Integer> {
    @EntityGraph(attributePaths = {"clazz"})
    @Query(value = "SELECT q FROM ClassQna q WHERE q.user.id = :userId AND q.lecture IS NULL AND q.isDeleted = false ORDER BY q.createdAt DESC, q.qnaId DESC",
            countQuery = "SELECT COUNT(q) FROM ClassQna q WHERE q.user.id = :userId AND q.lecture IS NULL AND q.isDeleted = false")
    Page<ClassQna> findMyClassQnas(@Param("userId") Integer userId, Pageable pageable);

    @Query("SELECT q FROM ClassQna q WHERE q.qnaId IN :ids")
    List<ClassQna> findAllForMyDelete(@Param("ids") List<Integer> ids);

    // 클래스 상세 Q&A 목록 : 삭제 안 된 문의만 최신순
    // @EntityGraph: 작성자(users)를 같이 꺼내서 문의마다 작성자를 따로 조회하는 N+1 방지
    @EntityGraph(attributePaths = {"user"})
    @Query("""
            SELECT q FROM ClassQna q
            WHERE q.clazz.classId = :classId
              AND q.lecture IS NULL
              AND q.isDeleted = false
            ORDER BY q.qnaId DESC
            """)
    Page<ClassQna> findQnaList(@Param("classId") Integer classId, Pageable pageable);

    // 강의 질문 목록 : 강의가 이 클래스 것인지는 서비스에서 먼저 확인함
    @EntityGraph(attributePaths = {"user"})
    @Query("""
            SELECT q FROM ClassQna q
            WHERE q.lecture.lectureId = :lectureId
              AND q.isDeleted = false
            ORDER BY q.qnaId DESC
            """)
    Page<ClassQna> findLectureQnaList(@Param("lectureId") Integer lectureId, Pageable pageable);
}

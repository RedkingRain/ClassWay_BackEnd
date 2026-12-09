package com.greenproject.classway.repository;

import com.greenproject.classway.entity.ClassQna;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.List;

public interface ClassQnaRepository extends JpaRepository<ClassQna, Integer> {
    @EntityGraph(attributePaths = {"clazz", "user", "lecture"})
    @Query("""
            SELECT q FROM ClassQna q
            WHERE q.clazz.tutor.tutorId = :tutorId
              AND q.isDeleted = false
              AND (:answered IS NULL OR (:answered = true AND q.answer IS NOT NULL)
                   OR (:answered = false AND q.answer IS NULL))
              AND (:lectureOnly IS NULL OR (:lectureOnly = true AND q.lecture IS NOT NULL)
                   OR (:lectureOnly = false AND q.lecture IS NULL))
            ORDER BY q.createdAt DESC, q.qnaId DESC
            """)
    Page<ClassQna> findTutorQnas(@Param("tutorId") Integer tutorId,
                                  @Param("answered") Boolean answered,
                                  @Param("lectureOnly") Boolean lectureOnly,
                                  Pageable pageable);

    @Query("""
            SELECT COUNT(q) FROM ClassQna q
            WHERE q.clazz.tutor.tutorId = :tutorId AND q.isDeleted = false AND q.answer IS NULL
              AND (:lectureOnly IS NULL OR (:lectureOnly = true AND q.lecture IS NOT NULL)
                   OR (:lectureOnly = false AND q.lecture IS NULL))
            """)
    long countTutorWaitingQnas(@Param("tutorId") Integer tutorId,
                               @Param("lectureOnly") Boolean lectureOnly);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT q FROM ClassQna q
            JOIN FETCH q.user
            WHERE q.qnaId = :qnaId AND q.clazz.tutor.tutorId = :tutorId AND q.isDeleted = false
            """)
    java.util.Optional<ClassQna> findTutorQnaForUpdate(@Param("qnaId") Integer qnaId,
                                                        @Param("tutorId") Integer tutorId);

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

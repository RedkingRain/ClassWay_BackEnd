package com.greenproject.classway.repository;

import com.greenproject.classway.entity.StudyPost;
import com.greenproject.classway.global.StudyPostType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StudyPostRepository extends JpaRepository<StudyPost, Integer> {
    // 학습 게시판 목록: 고정 공지 -> 공지 -> 자료, 같은 묶음 안에서는 최신순
    @Query("""
            SELECT p
            FROM StudyPost p
            WHERE p.clazz.classId = :classId
            ORDER BY p.isPinned DESC, CASE WHEN p.type = :notice THEN 0 ELSE 1 END, p.createdAt DESC, p.postId DESC
            """)
    List<StudyPost> findBoardList(@Param("classId") Integer classId,
                                  @Param("notice") StudyPostType notice);

    // 게시물 번호만으로 찾으면 다른 클래스 게시물이 열려서 클래스 번호도 같이 확인
    @Query("SELECT p FROM StudyPost p WHERE p.clazz.classId = :classId AND p.postId = :postId")
    Optional<StudyPost> findClassPost(@Param("classId") Integer classId, @Param("postId") Integer postId);

    // 삭제 요청 번호가 모두 이 클래스 게시물인지 개수로 확인
    @Query("SELECT COUNT(p) FROM StudyPost p WHERE p.clazz.classId = :classId AND p.postId IN :postIds")
    long countClassPosts(@Param("classId") Integer classId, @Param("postIds") List<Integer> postIds);

    @Modifying
    @Query("DELETE FROM StudyPost p WHERE p.clazz.classId = :classId AND p.postId IN :postIds")
    void deleteClassPosts(@Param("classId") Integer classId, @Param("postIds") List<Integer> postIds);
}

package com.greenproject.classway.repository;

import com.greenproject.classway.entity.StudyPost;
import com.greenproject.classway.global.StudyPostType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface StudyPostRepository extends JpaRepository<StudyPost, Integer> {
    // 학습 게시판 목록: 고정 공지 -> 공지 -> 자료, 같은 묶음 안에서는 최신순 (자료는 고정 값이 있어도 무시)
    @Query("""
            SELECT p
            FROM StudyPost p
            WHERE p.clazz.classId = :classId
            ORDER BY CASE WHEN p.type = :notice AND p.isPinned = true THEN 0
                                      WHEN p.type = :notice THEN 1
                                      ELSE 2 END,
                                 p.createdAt DESC, p.postId DESC
            """)
    List<StudyPost> findBoardList(@Param("classId") Integer classId,
                                  @Param("notice") StudyPostType notice);

    // 게시물 번호만으로 찾으면 다른 클래스 게시물이 열려서 클래스 번호도 같이 확인
    @Query("SELECT p FROM StudyPost p WHERE p.clazz.classId = :classId AND p.postId = :postId")
    Optional<StudyPost> findClassPost(@Param("classId") Integer classId, @Param("postId") Integer postId);

    // 조회수 +1: DB가 직접 더해서 동시에 열어도 숫자가 맞고, 제목, 본문을 덮어쓰지 않음
    @Modifying
    @Query("UPDATE StudyPost p SET p.viewCount = p.viewCount + 1 WHERE p.postId = :postId")
    int increaseViewCount(@Param("postId") Integer postId);

    // 조회수 칸 값: 동시에 연 사람 수까지 반영된 숫자를 돌려주려고 DB에서 새로 읽음
    @Query("SELECT p.viewCount FROM StudyPost p WHERE p.postId = :postId")
    Integer findViewCount(@Param("postId") Integer postId);

    // 삭제 요청 번호가 모두 이 클래스 게시물인지 개수로 확인
    @Query("SELECT COUNT(p) FROM StudyPost p WHERE p.clazz.classId = :classId AND p.postId IN :postIds")
    long countClassPosts(@Param("classId") Integer classId, @Param("postIds") List<Integer> postIds);

    @Modifying
    @Query("DELETE FROM StudyPost p WHERE p.clazz.classId = :classId AND p.postId IN :postIds")
    void deleteClassPosts(@Param("classId") Integer classId, @Param("postIds") List<Integer> postIds);

    interface NoticeCountProjection {
        Integer getClassId();
        Long getNoticeCount();
    }

    // 여러 클래스의 최근 공지 수 일괄 조회 (N+1 방지)
    @Query("""
            SELECT p.clazz.classId AS classId, COUNT(p) AS noticeCount
            FROM StudyPost p
            WHERE p.clazz.classId IN :classIds
              AND p.type = :noticeType
              AND p.createdAt >= :since
            GROUP BY p.clazz.classId
            """)
    List<NoticeCountProjection> countRecentNoticesByClassIds(
            @Param("classIds") List<Integer> classIds,
            @Param("noticeType") StudyPostType noticeType,
            @Param("since") LocalDateTime since
    );
}

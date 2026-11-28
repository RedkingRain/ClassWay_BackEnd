package com.greenproject.classway.repository;

import com.greenproject.classway.entity.StudyPostFile;
import com.greenproject.classway.global.FileStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface StudyPostFileRepository extends JpaRepository<StudyPostFile, Integer> {
    // 게시판 목록의 첨부 아이콘: 게시물마다 조회하지 않고 번호를 모아 한 번에
    @Query("""
            SELECT DISTINCT f.post.postId FROM StudyPostFile f
            WHERE f.post.postId IN :postIds
              AND f.status = :status
            """)
    List<Integer> findPostIdsWithFile(@Param("postIds") List<Integer> postIds,
                                      @Param("status") FileStatus status);
}
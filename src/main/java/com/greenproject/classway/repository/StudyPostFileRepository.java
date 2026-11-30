package com.greenproject.classway.repository;

import com.greenproject.classway.entity.StudyPostFile;
import com.greenproject.classway.global.FileStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StudyPostFileRepository extends JpaRepository<StudyPostFile, Integer> {
    // 게시판 목록의 첨부 아이콘: 게시물마다 조회하지 않고 번호를 모아 한 번에
    @Query("""
            SELECT DISTINCT f.post.postId FROM StudyPostFile f
            WHERE f.post.postId IN :postIds
              AND f.status = :status
            """)
    List<Integer> findPostIdsWithFile(@Param("postIds") List<Integer> postIds,
                                      @Param("status") FileStatus status);

    @Query("SELECT f FROM StudyPostFile f WHERE f.post.postId = :postId AND f.status = :status ORDER BY f.fileId")
    List<StudyPostFile> findPostFiles(@Param("postId") Integer postId, @Param("status") FileStatus status);

    // 파일 번호만으로 찾으면 다른 클래스 자료를 내려받을 수 있어서 게시물, 클래스 번호도 같이 확인
    @Query("""
            SELECT f FROM StudyPostFile f
            WHERE f.fileId = :fileId
              AND f.post.postId = :postId
              AND f.post.clazz.classId = :classId
              AND f.status = :status
            """)
    Optional<StudyPostFile> findDownloadFile(@Param("classId") Integer classId,
                                             @Param("postId") Integer postId,
                                             @Param("fileId") Integer fileId,
                                             @Param("status") FileStatus status);

    @Modifying
    @Query("DELETE FROM StudyPostFile f WHERE f.post.postId = :postId AND f.fileId IN :fileIds")
    void deletePostFiles(@Param("postId") Integer postId, @Param("fileIds") List<Integer> fileIds);

    @Modifying
    @Query("DELETE FROM StudyPostFile f WHERE f.post.postId IN :postIds")
    void deleteByPostIdIn(@Param("postIds") List<Integer> postIds);
}
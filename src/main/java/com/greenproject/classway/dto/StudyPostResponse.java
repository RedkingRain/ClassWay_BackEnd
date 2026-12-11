package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

// 학습 게시물 상세 (GET /study/{classId}/posts/{postId}), 수정 화면도 같이 씀
@Getter
@Builder
@AllArgsConstructor
public class StudyPostResponse {
    private final Integer classId;
    private final String classTitle;
    private final Integer postId;
    private final String type;                 // NOTICE / MATERIAL
    private final Boolean isPinned;            // 수정 화면 상단 고정 체크 칸
    private final String title;
    private final String content;
    private final String tutorNickname;
    private final LocalDateTime createdAt;
    private final LocalDateTime updatedAt;
    private final Integer viewCount;
    private final Boolean isTutor;             // 수정/삭제 버튼 표시용
    private final List<FileInfo> files;

    // 서버 저장 경로(file_url)는 내려주지 않음
    @Getter
    @Builder
    @AllArgsConstructor
    public static class FileInfo {
        private final Integer fileId;
        private final String fileName;
    }
}
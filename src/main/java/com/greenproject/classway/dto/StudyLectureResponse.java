package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

// 강의 컨텐츠 조회 응답 (GET /study/{classId}/lectures/{lectureId})
@Getter
@Builder
@AllArgsConstructor
public class StudyLectureResponse {
    private final Integer classId;
    private final String classTitle;
    private final Integer chapterId;
    private final String chapterTitle;
    private final Integer lectureId;
    private final String title;
    private final String tutorNickname;        // 강사 이메일은 보내지 않음
    private final Integer durationMinutes;
    private final Integer durationSec;
    private final String videoUrl;             // iframe 주소 변환은 프론트에서
    private final String content;              // 에디터 HTML, 프론트에서 DOMPurify로 정화 후 표시
    private final Boolean isTutor;             // 수정/삭제 버튼 표시용 (관리자는 false)
    private final StudyDashboardResponse.LectureInfo prevLecture;  // 첫 강의면 null
    private final StudyDashboardResponse.LectureInfo nextLecture;  // 마지막 강의면 null
    private final List<StudyDashboardResponse.ChapterInfo> chapters;
}

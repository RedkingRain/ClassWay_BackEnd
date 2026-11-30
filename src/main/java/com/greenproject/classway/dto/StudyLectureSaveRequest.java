package com.greenproject.classway.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// 강의 컨텐츠 등록, 수정 요청 (POST /study/{classId}/lectures, PUT /study/{classId}/lectures/{lectureId})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class StudyLectureSaveRequest {
    @NotNull(message = "챕터를 선택해주세요.")
    private Integer chapterId;

    @NotBlank(message = "제목을 입력해주세요.")
    @Size(max = 100, message = "제목은 100자까지 입력할 수 있습니다.")
    private String title;

    @NotBlank(message = "영상 주소를 입력해주세요.")
    @Size(max = 255, message = "영상 주소가 너무 깁니다.")
    private String videoUrl;

    @NotNull(message = "영상 길이를 입력해주세요.")
    @Min(value = 1, message = "영상 길이는 1초 이상이어야 합니다.")
    private Integer durationSec;

    @NotBlank(message = "내용을 입력해주세요.")
    private String content;
}
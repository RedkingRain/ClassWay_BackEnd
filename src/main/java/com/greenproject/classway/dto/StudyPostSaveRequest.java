package com.greenproject.classway.dto;

import com.greenproject.classway.global.StudyPostType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

// 학습 게시물 등록, 수정 요청 (multipart/form-data, 파일과 글을 한 번에 받음)
@Getter
@Setter
@NoArgsConstructor
public class StudyPostSaveRequest {
    @NotNull(message = "구분을 선택해주세요.")
    private StudyPostType type;

    @NotBlank(message = "제목을 입력해주세요.")
    @Size(max = 100, message = "제목은 100자까지 입력할 수 있습니다.")
    private String title;

    @NotBlank(message = "내용을 입력해주세요.")
    private String content;

    // 공지만 고정됨, 안 보내면 기존 상태 유지 (자료로 보내면 서버가 false로 저장)
    private Boolean isPinned;

    private List<MultipartFile> files;

    // 수정할 때만 씀: 지울 기존 첨부 번호
    private List<Integer> deleteFileIds;
}
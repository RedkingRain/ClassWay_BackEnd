package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.core.io.Resource;

// 학습 게시물 첨부 다운로드 결과 (Service -> Controller 전달용, JSON 응답 아님)
@AllArgsConstructor
@Getter
public class StudyPostFileDownload {
    private final Resource resource;
    private final String contentType;
    private final String fileName;
}
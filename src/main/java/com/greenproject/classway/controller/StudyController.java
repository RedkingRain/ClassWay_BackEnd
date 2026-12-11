package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.ClassQnaCreateRequest;
import com.greenproject.classway.dto.ClassQnaListResponse;
import com.greenproject.classway.dto.StudyDashboardResponse;
import com.greenproject.classway.dto.StudyLectureResponse;
import com.greenproject.classway.dto.StudyLectureSaveRequest;
import com.greenproject.classway.dto.StudyPostFileDownload;
import com.greenproject.classway.dto.StudyPostResponse;
import com.greenproject.classway.dto.StudyPostSaveRequest;
import com.greenproject.classway.service.StudyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Tag(name = "ClassWay 클래스 학습 API", description = "클래스 학습 페이지(강의실) API 모듈입니다.")
@RestController
@RequestMapping("/study")
@AllArgsConstructor
public class StudyController {
    private final StudyService studyService;

    @Operation(summary = "학습 대시보드 조회 API", description = "구매자, 클래스 강사, 관리자만. 클래스 정보, 챕터별 강의 목록(온라인), 공지/자료 목록")
    @GetMapping("/{classId}")
    public ResponseEntity<ApiResponse<StudyDashboardResponse>> getDashboard(@PathVariable Integer classId) {
        StudyDashboardResponse result = studyService.getDashboard(classId);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "강의 컨텐츠 조회 API", description = "구매자, 클래스 강사, 관리자만. 강의 본문, 영상 주소, 이전/다음 강의, 오른쪽 강의 목록")
    @GetMapping("/{classId}/lectures/{lectureId}")
    public ResponseEntity<ApiResponse<StudyLectureResponse>> getLecture(@PathVariable Integer classId,
                                                                        @PathVariable Integer lectureId) {
        StudyLectureResponse result = studyService.getLecture(classId, lectureId);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "강의 질문 목록 조회 API", description = "구매자, 클래스 강사, 관리자만. 최신순, size 기본 5, 최대 20")
    @GetMapping("/{classId}/lectures/{lectureId}/qnas")
    public ResponseEntity<ApiResponse<ClassQnaListResponse>> getLectureQnas(@PathVariable Integer classId,
                                                                            @PathVariable Integer lectureId,
                                                                            @RequestParam(defaultValue = "0") int page,
                                                                            @RequestParam(defaultValue = "5") int size) {
        ClassQnaListResponse result = studyService.getLectureQnas(classId, lectureId, page, size);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "강의 질문 등록 API", description = "수강생만(강사, 관리자 403). 같은 강의 수강생에게 공개, isSecret이 true면 400. 등록하면 클래스 강사에게 알림. 새 질문 번호 반환")
    @PostMapping("/{classId}/lectures/{lectureId}/qnas")
    public ResponseEntity<ApiResponse<Integer>> createLectureQna(@PathVariable Integer classId,
                                                                 @PathVariable Integer lectureId,
                                                                 @Valid @RequestBody ClassQnaCreateRequest request) {
        Integer qnaId = studyService.createLectureQna(classId, lectureId, request);
        return ResponseEntity.ok(ApiResponse.ok(qnaId));
    }

    @Operation(summary = "강의 컨텐츠 수정 API", description = "클래스를 만든 강사만. 챕터를 바꾸면 새 챕터 맨 끝으로 감")
    @PatchMapping("/{classId}/lectures/{lectureId}")
    public ResponseEntity<ApiResponse<Void>> updateLecture(@PathVariable Integer classId,
                                                           @PathVariable Integer lectureId,
                                                           @Valid @RequestBody StudyLectureSaveRequest request) {
        studyService.updateLecture(classId, lectureId, request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "강의 컨텐츠 삭제 API", description = "클래스를 만든 강사만. ?lectureIds=29,30 처럼 1개 또는 여러 개")
    @DeleteMapping("/{classId}/lectures")
    public ResponseEntity<ApiResponse<Void>> deleteLectures(@PathVariable Integer classId,
                                                            @RequestParam(required = false) List<Integer> lectureIds) {
        studyService.deleteLectures(classId, lectureIds);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "학습 게시물 조회 API", description = "구매자, 클래스 강사, 관리자만. 볼 때마다 조회수 1 증가, 수정 화면도 이 API 사용")
    @GetMapping("/{classId}/posts/{postId}")
    public ResponseEntity<ApiResponse<StudyPostResponse>> getPost(@PathVariable Integer classId,
                                                                  @PathVariable Integer postId) {
        StudyPostResponse result = studyService.getPost(classId, postId);
        return ResponseEntity.ok(ApiResponse.ok(result));
    }

    @Operation(summary = "학습 게시물 등록 API", description = "클래스를 만든 강사만. multipart/form-data, 첨부 3개까지(파일당 10MB). 새 게시물 번호 반환")
    @PostMapping(value = "/{classId}/posts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Integer>> createPost(@PathVariable Integer classId,
                                                           @Valid @ModelAttribute StudyPostSaveRequest request) {
        Integer postId = studyService.createPost(classId, request);
        return ResponseEntity.ok(ApiResponse.ok(postId));
    }

    @Operation(summary = "학습 게시물 수정 API", description = "클래스를 만든 강사만. multipart/form-data, deleteFileIds로 기존 첨부 삭제, files로 새 첨부 추가")
    @PatchMapping(value = "/{classId}/posts/{postId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Void>> updatePost(@PathVariable Integer classId,
                                                        @PathVariable Integer postId,
                                                        @Valid @ModelAttribute StudyPostSaveRequest request) {
        studyService.updatePost(classId, postId, request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "학습 게시물 삭제 API", description = "클래스를 만든 강사만. ?postIds=1,2 처럼 1개 또는 여러 개")
    @DeleteMapping("/{classId}/posts")
    public ResponseEntity<ApiResponse<Void>> deletePosts(@PathVariable Integer classId,
                                                         @RequestParam(required = false) List<Integer> postIds) {
        studyService.deletePosts(classId, postIds);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @Operation(summary = "학습 게시물 첨부 다운로드 API", description = "파일 바이너리 응답 (JSON 아님). 구매자, 클래스 강사, 관리자만")
    @GetMapping("/{classId}/posts/{postId}/files/{fileId}")
    public ResponseEntity<Resource> getPostFile(@PathVariable Integer classId,
                                                @PathVariable Integer postId,
                                                @PathVariable Integer fileId) {
        StudyPostFileDownload file = studyService.getPostFile(classId, postId, fileId);

        // 강사가 올린 파일이 브라우저에서 열려 실행되지 않게 항상 내려받기(attachment)
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.getFileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.getContentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(file.getResource());
    }

    @Operation(summary = "클래스 승인 요청 API", description = "클래스를 만든 강사만. DRAFT 상태일 때 PENDING으로 바꿈")
    @PatchMapping("/{classId}/approval-request")
    public ResponseEntity<ApiResponse<Void>> requestApproval(@PathVariable Integer classId) {
        studyService.requestApproval(classId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}
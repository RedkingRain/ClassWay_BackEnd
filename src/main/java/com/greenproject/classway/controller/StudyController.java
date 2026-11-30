package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.StudyDashboardResponse;
import com.greenproject.classway.dto.StudyLectureResponse;
import com.greenproject.classway.dto.StudyLectureSaveRequest;
import com.greenproject.classway.service.StudyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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

    @Operation(summary = "강의 컨텐츠 등록 API", description = "클래스를 만든 강사만, 온라인 클래스만. 새 강의 번호를 돌려줌")
    @PostMapping("/{classId}/lectures")
    public ResponseEntity<ApiResponse<Integer>> createLecture(@PathVariable Integer classId,
                                                              @Valid @RequestBody StudyLectureSaveRequest request) {
        Integer lectureId = studyService.createLecture(classId, request);
        return ResponseEntity.ok(ApiResponse.ok(lectureId));
    }

    @Operation(summary = "강의 컨텐츠 수정 API", description = "클래스를 만든 강사만. 챕터를 바꾸면 새 챕터 맨 끝으로 감")
    @PutMapping("/{classId}/lectures/{lectureId}")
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

    @Operation(summary = "클래스 승인 요청 API", description = "클래스를 만든 강사만. DRAFT 상태일 때 PENDING으로 바꿈")
    @PatchMapping("/{classId}/approval-request")
    public ResponseEntity<ApiResponse<Void>> requestApproval(@PathVariable Integer classId) {
        studyService.requestApproval(classId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}
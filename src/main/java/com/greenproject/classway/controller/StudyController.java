package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.StudyDashboardResponse;
import com.greenproject.classway.service.StudyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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

    @Operation(summary = "클래스 승인 요청 API", description = "클래스를 만든 강사만. DRAFT 상태일 때 PENDING으로 바꿈")
    @PatchMapping("/{classId}/approval-request")
    public ResponseEntity<ApiResponse<Void>> requestApproval(@PathVariable Integer classId) {
        studyService.requestApproval(classId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}
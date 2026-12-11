package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.OperationsStatisticsResponse;
import com.greenproject.classway.service.OperationsStatisticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class OperationsStatisticsController {
    private final OperationsStatisticsService service;

    @GetMapping("/admin/statistics")
    public ResponseEntity<ApiResponse<OperationsStatisticsResponse>> admin(
            @RequestParam(defaultValue = "MONTH") String period,
            @RequestParam(required = false) Integer classId) {
        return ResponseEntity.ok(ApiResponse.ok(service.admin(period, classId)));
    }

    @GetMapping("/tutor/statistics")
    public ResponseEntity<ApiResponse<OperationsStatisticsResponse>> tutor(
            @RequestParam(defaultValue = "MONTH") String period,
            @RequestParam(required = false) Integer classId) {
        return ResponseEntity.ok(ApiResponse.ok(service.tutor(period, classId)));
    }
}

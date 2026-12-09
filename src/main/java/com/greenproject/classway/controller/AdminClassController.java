package com.greenproject.classway.controller;

import com.greenproject.classway.dto.AdminClassResponse;
import com.greenproject.classway.dto.AdminClassStatusRequest;
import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.service.AdminClassService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/classes")
@RequiredArgsConstructor
public class AdminClassController {
    private final AdminClassService adminClassService;

    @GetMapping
    public ResponseEntity<ApiResponse<AdminClassResponse>> getClasses(
            @RequestParam(required = false) ClassStatus status,
            @RequestParam(required = false) Integer categoryId,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(ApiResponse.ok(
                adminClassService.getClasses(status, categoryId, keyword, page, size)));
    }

    @PatchMapping("/{classId}/status")
    public ResponseEntity<ApiResponse<Void>> changeStatus(@PathVariable Integer classId,
                                                           @Valid @RequestBody AdminClassStatusRequest request) {
        adminClassService.changeStatus(classId, request);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

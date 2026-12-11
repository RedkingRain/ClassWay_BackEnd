package com.greenproject.classway.controller;

import com.greenproject.classway.dto.AdminCategoryRequest;
import com.greenproject.classway.dto.AdminCategoryResponse;
import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.service.AdminCategoryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/categories")
@RequiredArgsConstructor
public class AdminCategoryController {
    private final AdminCategoryService service;

    @GetMapping
    public ResponseEntity<ApiResponse<AdminCategoryResponse>> list() {
        return ResponseEntity.ok(ApiResponse.ok(service.list()));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Void>> create(@Valid @RequestBody AdminCategoryRequest.Name request) {
        service.create(request.name());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @PatchMapping("/{categoryId}")
    public ResponseEntity<ApiResponse<Void>> rename(@PathVariable Integer categoryId,
                                                     @Valid @RequestBody AdminCategoryRequest.Name request) {
        service.rename(categoryId, request.name());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @PatchMapping("/{categoryId}/visibility")
    public ResponseEntity<ApiResponse<Void>> setVisibility(@PathVariable Integer categoryId,
                                                            @Valid @RequestBody AdminCategoryRequest.Visibility request) {
        service.setVisibility(categoryId, request.active());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @DeleteMapping("/{categoryId}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Integer categoryId) {
        service.delete(categoryId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

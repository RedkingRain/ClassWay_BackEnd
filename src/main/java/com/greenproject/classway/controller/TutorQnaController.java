package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.TutorQnaAnswerRequest;
import com.greenproject.classway.dto.TutorQnaPageResponse;
import com.greenproject.classway.service.TutorQnaService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/tutor/qnas")
@RequiredArgsConstructor
public class TutorQnaController {
    private final TutorQnaService tutorQnaService;

    @GetMapping
    public ResponseEntity<ApiResponse<TutorQnaPageResponse>> getQnas(
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "ALL") String type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(ApiResponse.ok(tutorQnaService.getQnas(status, type, page, size)));
    }

    @PostMapping("/{qnaId}/answer")
    public ResponseEntity<ApiResponse<Void>> createAnswer(@PathVariable Integer qnaId,
            @Valid @RequestBody TutorQnaAnswerRequest request) {
        tutorQnaService.createAnswer(qnaId, request.answer());
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @PatchMapping("/{qnaId}/answer")
    public ResponseEntity<ApiResponse<Void>> updateAnswer(@PathVariable Integer qnaId,
            @Valid @RequestBody TutorQnaAnswerRequest request) {
        tutorQnaService.updateAnswer(qnaId, request.answer());
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.TutorApplicationStatusResponse;
import com.greenproject.classway.dto.TutorReapplicationContextResponse;
import com.greenproject.classway.entity.Tutor;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.repository.TutorRepository;
import com.greenproject.classway.repository.TutorsCareerFileRepository;
import com.greenproject.classway.repository.UserRepository;
import com.greenproject.classway.service.TutorReapplicationService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/tutor/application")
@RequiredArgsConstructor
public class TutorApplicationController {
    private final UserRepository userRepository;
    private final TutorReapplicationService reapplicationService;
    private final TutorRepository tutorRepository;
    private final TutorsCareerFileRepository careerFileRepository;

    @GetMapping("/reapply")
    public ResponseEntity<ApiResponse<TutorReapplicationContextResponse>> getReapplicationContext() {
        return ResponseEntity.ok(ApiResponse.ok(reapplicationService.getContext()));
    }

    @PatchMapping(value = "/reapply", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Void>> reapply(
            @RequestParam(defaultValue = "") String career,
            @RequestParam(required = false) List<Integer> retainedFileIds,
            @RequestParam(required = false) List<MultipartFile> documentFiles) {
        reapplicationService.reapply(career, retainedFileIds, documentFiles);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<ApiResponse<TutorApplicationStatusResponse>> getStatus() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        Integer userId = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다."))
                .getId();
        Tutor tutor = tutorRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("강사 신청 내역을 찾을 수 없습니다."));
        var files = careerFileRepository.findByTutorOrderByFileIdAsc(tutor).stream()
                .map(file -> {
                    String name = file.getFileName();
                    return name.length() > 37 && name.charAt(36) == '_' ? name.substring(37) : name;
                }).toList();
        return ResponseEntity.ok(ApiResponse.ok(new TutorApplicationStatusResponse(
                tutor.getApprovalStatus().name(), tutor.getAppliedAt(), tutor.getApprovedAt(),
                tutor.getRejectReason(), tutor.getCareer(), files)));
    }
}

package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.TutorStudentListResponse;
import com.greenproject.classway.service.TutorStudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/tutor/classes/{classId}/students")
@RequiredArgsConstructor
public class TutorStudentController {
    private final TutorStudentService studentService;

    @GetMapping
    public ResponseEntity<ApiResponse<TutorStudentListResponse>> getStudents(
            @PathVariable Integer classId, @RequestParam(required = false) Integer scheduleId,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String name,
            @AuthenticationPrincipal UserDetails userDetails) {
        String email = userDetails != null ? userDetails.getUsername() : null;
        return ResponseEntity.ok(ApiResponse.ok(studentService.getStudents(classId, scheduleId, status, name, email)));
    }
}

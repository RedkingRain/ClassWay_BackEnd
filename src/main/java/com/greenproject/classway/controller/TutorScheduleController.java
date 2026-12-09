package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.TutorScheduleCapacityRequest;
import com.greenproject.classway.dto.TutorScheduleCreateRequest;
import com.greenproject.classway.dto.TutorScheduleResponse;
import com.greenproject.classway.dto.TutorScheduleSaveRequest;
import com.greenproject.classway.service.TutorScheduleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/tutor/classes/{classId}/schedules")
@RequiredArgsConstructor
public class TutorScheduleController {
    private final TutorScheduleService scheduleService;

    @PutMapping
    public ResponseEntity<ApiResponse<Void>> saveChanges(
            @PathVariable Integer classId, @Valid @RequestBody TutorScheduleSaveRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        scheduleService.saveChanges(classId, email(userDetails), request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @GetMapping
    public ResponseEntity<ApiResponse<TutorScheduleResponse>> getSchedules(
            @PathVariable Integer classId, @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(ApiResponse.ok(scheduleService.getSchedules(classId, email(userDetails))));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Integer>> createSchedules(
            @PathVariable Integer classId, @Valid @RequestBody TutorScheduleCreateRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(ApiResponse.ok(scheduleService.createSchedules(classId, email(userDetails), request)));
    }

    @PatchMapping("/{scheduleId}/capacity")
    public ResponseEntity<ApiResponse<Void>> updateCapacity(
            @PathVariable Integer classId, @PathVariable Integer scheduleId,
            @Valid @RequestBody TutorScheduleCapacityRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        scheduleService.updateCapacity(classId, scheduleId, email(userDetails), request);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @DeleteMapping("/{scheduleId}")
    public ResponseEntity<ApiResponse<Void>> deleteSchedule(
            @PathVariable Integer classId, @PathVariable Integer scheduleId,
            @AuthenticationPrincipal UserDetails userDetails) {
        scheduleService.deleteSchedule(classId, scheduleId, email(userDetails));
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @PostMapping("/{scheduleId}/cancel")
    public ResponseEntity<ApiResponse<Void>> cancelSchedule(
            @PathVariable Integer classId, @PathVariable Integer scheduleId,
            @AuthenticationPrincipal UserDetails userDetails) {
        scheduleService.cancelSchedule(classId, scheduleId, email(userDetails));
        return ResponseEntity.ok(ApiResponse.ok());
    }

    private String email(UserDetails userDetails) {
        return userDetails != null ? userDetails.getUsername() : null;
    }
}

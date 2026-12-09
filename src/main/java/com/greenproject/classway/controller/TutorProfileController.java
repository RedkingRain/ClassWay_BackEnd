package com.greenproject.classway.controller;

import com.greenproject.classway.dto.ApiResponse;
import com.greenproject.classway.dto.TutorProfileResponse;
import com.greenproject.classway.dto.TutorProfileUpdateRequest;
import com.greenproject.classway.service.TutorProfileService;
import com.greenproject.classway.service.UserService;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/tutor/profile")
@RequiredArgsConstructor
public class TutorProfileController {
    private final TutorProfileService profileService;
    private final UserService userService;

    @PostMapping(value = "/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Void>> updateImage(@RequestPart("image") MultipartFile image) {
        profileService.getProfile();
        userService.updateProfileImage(image, 2L * 1024 * 1024);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @DeleteMapping("/image")
    public ResponseEntity<ApiResponse<Void>> deleteImage() {
        profileService.getProfile();
        userService.deleteProfileImage();
        return ResponseEntity.ok(ApiResponse.ok());
    }

    @GetMapping
    public ResponseEntity<ApiResponse<TutorProfileResponse>> getProfile() {
        return ResponseEntity.ok(ApiResponse.ok(profileService.getProfile()));
    }

    @PatchMapping
    public ResponseEntity<ApiResponse<Void>> updateProfile(@Valid @RequestBody TutorProfileUpdateRequest request) {
        profileService.updateProfile(request);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

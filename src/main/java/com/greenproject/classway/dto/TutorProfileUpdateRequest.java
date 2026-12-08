package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record TutorProfileUpdateRequest(
        @NotBlank @Size(min = 2, max = 10) String nickname,
        @NotBlank @Pattern(regexp = "^01[0-9]-?[0-9]{3,4}-?[0-9]{4}$") String phone,
        @Size(max = 40) String intro,
        String career) {
}

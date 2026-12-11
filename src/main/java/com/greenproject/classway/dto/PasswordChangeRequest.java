package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PasswordChangeRequest(
        @NotBlank String currentPassword,
        @NotBlank @Size(max = 20) String newPassword,
        @NotBlank String confirmPassword) {
}

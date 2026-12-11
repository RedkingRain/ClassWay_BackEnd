package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class AdminCategoryRequest {
    public record Name(@NotBlank @Size(max = 50) String name) {}

    public record Visibility(@NotNull Boolean active) {}
}

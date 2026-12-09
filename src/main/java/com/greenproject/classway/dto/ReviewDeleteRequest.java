package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

public record ReviewDeleteRequest(@NotEmpty List<@NotNull Integer> reviewIds) {}

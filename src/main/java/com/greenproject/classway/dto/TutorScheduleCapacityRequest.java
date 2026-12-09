package com.greenproject.classway.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record TutorScheduleCapacityRequest(@NotNull @Min(1) Integer capacity) {
}

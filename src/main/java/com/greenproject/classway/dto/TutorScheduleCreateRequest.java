package com.greenproject.classway.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;

public record TutorScheduleCreateRequest(@NotNull LocalDate startDate, @NotNull LocalDate endDate,
                                         @NotEmpty Set<DayOfWeek> daysOfWeek, @NotNull LocalTime startTime,
                                         @NotNull @Min(1) Integer runningMinutes,
                                         @NotNull @Min(1) Integer capacity) {
}

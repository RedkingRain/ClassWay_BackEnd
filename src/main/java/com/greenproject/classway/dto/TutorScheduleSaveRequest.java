package com.greenproject.classway.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;
import java.util.List;

public record TutorScheduleSaveRequest(
        @NotNull List<@Valid NewSchedule> create,
        @NotNull List<@Valid CapacityChange> capacities,
        List<@NotNull Integer> cancelIds,
        @NotNull List<@NotNull Integer> deleteIds
) {
    public TutorScheduleSaveRequest {
        if (cancelIds == null) cancelIds = List.of();
    }

    public record NewSchedule(@NotNull LocalDateTime startAt, @NotNull @Min(1) Integer runningMinutes,
                              @NotNull @Min(1) Integer capacity) {
    }

    public record CapacityChange(@NotNull Integer scheduleId, @NotNull @Min(1) Integer capacity) {
    }
}

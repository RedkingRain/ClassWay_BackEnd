package com.greenproject.classway.dto;

import com.greenproject.classway.global.ClassStatus;
import jakarta.validation.constraints.NotNull;

public record AdminClassStatusRequest(@NotNull ClassStatus fromStatus,
                                      @NotNull ClassStatus toStatus) {}

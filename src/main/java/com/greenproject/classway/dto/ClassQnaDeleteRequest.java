package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

public record ClassQnaDeleteRequest(@NotEmpty List<@NotNull Integer> qnaIds) {
}

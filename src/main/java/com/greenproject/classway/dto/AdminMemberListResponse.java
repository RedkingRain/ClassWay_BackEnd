package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@AllArgsConstructor
@Getter
public class AdminMemberListResponse {
    private final long totalCount;
    private final int totalPages;
    private final int currentPage;
    private final List<AdminMemberResponse> members;
}

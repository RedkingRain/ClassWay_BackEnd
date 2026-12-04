package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public class AdminMemberDetailResponse {
    private final AdminMemberResponse member;
    private final long reservationCount;
    private final long orderCount;
}

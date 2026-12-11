package com.greenproject.classway.dto;

public record WithdrawalEligibilityResponse(boolean canWithdraw, String reason,
        boolean hasUpcomingOfflineReservations) {
}

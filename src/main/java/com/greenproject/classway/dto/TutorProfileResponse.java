package com.greenproject.classway.dto;

public record TutorProfileResponse(String email, String name, String nickname, String phone,
                                   String profileImage, String intro, String career, String provider) {
}

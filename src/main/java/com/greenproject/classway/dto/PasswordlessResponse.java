package com.greenproject.classway.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Getter;

public class PasswordlessResponse {

    // 로그인 시작
    @AllArgsConstructor
    @Getter
    public static class Login {
        private final String servicePassword; // 휴대폰 앱과 맞춰볼 인증 숫자
        private final Integer term;           // 남은 시간 (초)
        @JsonIgnore // 쿠키로만 보내고 응답 JSON에는 넣지 않음
        private final String flowToken;
    }

    // 로그인 결과
    @AllArgsConstructor
    @Getter
    public static class Result {
        private final String status;       // WAITING, APPROVED, CANCELED, EXPIRED, FAILED
        private final LoginResponse login; // APPROVED일 때만 값이 있음
    }

    // 등록 QR
    @AllArgsConstructor
    @Getter
    public static class Register {
        private final String qr;          // QR 이미지 (base64)
        private final String serverUrl;   // QR을 못 찍을 때 앱에 직접 넣는 서버 주소
        private final String registerKey; // QR을 못 찍을 때 앱에 직접 넣는 등록 코드
        private final Integer terms;      // QR 유효 시간 (초)
    }

    // 등록 여부
    @AllArgsConstructor
    @Getter
    public static class Status {
        private final Boolean enabled;
    }
}
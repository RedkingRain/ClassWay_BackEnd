package com.greenproject.classway.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// 서빙 API가 보내는 응답 {result, msg, code, data}
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PasswordlessServingResponse {
    private boolean result;
    private String code;
    private ServingData data;

    // API마다 채워지는 칸만 다르고 나머지는 비어 있음
    @Getter
    @Setter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ServingData {
        private Boolean exist;          // status
        private String qr;              // register
        private String serverUrl;       // register
        private String registerKey;     // register
        private int terms;              // register
        private String sessionId;       // login-trigger
        private String servicePassword; // login-trigger
        private int term;               // login-trigger
        private String auth;            // result
    }
}
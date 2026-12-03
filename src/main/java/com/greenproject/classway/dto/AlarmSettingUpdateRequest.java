package com.greenproject.classway.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 알림 설정 변경 요청, 토글 하나씩 보내서 동시에 눌러도 서로 덮어쓰지 않게 함
@NoArgsConstructor
@Getter
public class AlarmSettingUpdateRequest {
    @NotBlank(message = "알림 종류를 입력해주세요.")
    private String type; // CLASS_CONTENT, QNA, OFFLINE_CLASS, MARKETING

    // Boolean(대문자)이라 값을 안 보내면 null이 되어 false와 구분됨
    @NotNull(message = "알림 수신 여부를 입력해주세요.")
    private Boolean enabled;
}
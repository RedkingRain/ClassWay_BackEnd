package com.greenproject.classway.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

// 알림 설정 조회 응답 (MY-004), MyProfileResponse와 같은 모양으로 통일
@AllArgsConstructor
@Getter
public class AlarmSettingResponse {
    private final Boolean classContentAlarm; // 새 강의 컨텐츠 알림
    private final Boolean qnaAlarm;          // 문의 답변 알림
    private final Boolean offlineClassAlarm; // 오프라인 수업 하루 전 알림
    private final Boolean marketingAgree;    // 이벤트, 혜택 알림 (마케팅 수신 동의)
}
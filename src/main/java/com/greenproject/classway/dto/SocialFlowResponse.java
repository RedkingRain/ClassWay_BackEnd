package com.greenproject.classway.dto;

import lombok.Builder;
import lombok.Getter;

// 소셜 인증 뒤 결과 화면이 다음 화면을 고르는 데 쓰는 정보 (소셜 쪽 회원 번호는 넣지 않음)
@Getter
@Builder
public class SocialFlowResponse {
    private String status;          // MEMBER(바로 로그인) 또는 SIGNUP(가입 폼)
    private String from;            // LOGIN이면 가입 여부 팝업을 먼저 띄움
    private String email;           // 미리 채울 이메일, 없으면 null
    private Boolean emailVerified;  // true면 이메일 칸을 잠그고 인증번호 단계를 건너뜀
    private String name;            // 미리 채울 이름
    private String nickname;        // 미리 채울 닉네임
    private String phone;           // 미리 채울 전화번호 (지금은 네이버만)
}
package com.greenproject.classway.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// 소셜 가입 추가 정보, 이메일은 받지 않고 서버가 인증된 주소를 씀
@Getter
@Setter
@NoArgsConstructor
public class SocialSignupRequest {
    @NotBlank(message = "이름을 입력해주세요.")
    @Size(max = 50, message = "이름은 50자까지 입력할 수 있습니다.")
    private String name;

    @NotBlank(message = "닉네임을 입력해주세요.")
    @Size(min = 2, max = 10, message = "닉네임은 2~10자로 입력해주세요.")
    private String nickname;

    // 하이픈은 있어도 되고, 저장할 때 숫자만 남김 (아이디 찾기는 숫자만 보냄)
    @NotBlank(message = "전화번호를 입력해주세요.")
    @Pattern(regexp = "^01[016789]-?[0-9]{3,4}-?[0-9]{4}$", message = "전화번호 형식이 올바르지 않습니다.")
    private String phone;

    // 요청 이름은 일반 가입(SignupStudentRequest)처럼 밑줄 표기, @AssertTrue는 null을 통과시켜서 @NotNull을 같이 씀
    @JsonProperty("terms_agree")
    @NotNull(message = "이용약관에 동의해주세요.")
    @AssertTrue(message = "이용약관에 동의해주세요.")
    private Boolean termsAgree;

    @JsonProperty("privacy_agree")
    @NotNull(message = "개인정보 수집, 이용에 동의해주세요.")
    @AssertTrue(message = "개인정보 수집, 이용에 동의해주세요.")
    private Boolean privacyAgree;

    // 선택 약관, 안 보내면 SocialAuthService.signup()에서 false로 저장
    @JsonProperty("marketing_agree")
    private Boolean marketingAgree;
}
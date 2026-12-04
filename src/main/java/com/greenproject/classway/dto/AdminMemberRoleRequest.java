package com.greenproject.classway.dto;

import com.greenproject.classway.global.UserRole;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class AdminMemberRoleRequest {
    @NotNull(message = "변경할 권한은 필수입니다.")
    private UserRole role;
}

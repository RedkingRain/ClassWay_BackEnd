package com.greenproject.classway.dto;

import com.greenproject.classway.entity.User;
import com.greenproject.classway.global.UserRole;
import com.greenproject.classway.global.UserState;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class AdminMemberResponse {
    private final Integer userId;
    private final String name;
    private final String email;
    private final String nickname;
    private final String phone;
    private final UserRole role;
    private final UserState status;
    private final LocalDateTime createdAt;

    public AdminMemberResponse(User user) {
        this.userId = user.getId();
        this.name = user.getName();
        this.email = user.getEmail();
        this.nickname = user.getNickname();
        this.phone = user.getPhone();
        this.role = user.getRole();
        this.status = user.getStatus();
        this.createdAt = user.getCreatedAt();
    }
}

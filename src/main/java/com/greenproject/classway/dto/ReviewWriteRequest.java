package com.greenproject.classway.dto;

public record ReviewWriteRequest(
        Byte rating,
        String content
) {}

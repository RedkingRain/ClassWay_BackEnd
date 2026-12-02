package com.greenproject.classway.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// PKCE 변환(SHA-256 + Base64URL, 패딩 없음)이 맞는지 확인 (DB 없이 돌아감)
class SocialAuthServicePkceTest {

    @Test
    void openssl로_계산한_값과_같음() {
        // 기대값은 openssl dgst -sha256 -binary | base64 를 URL용 글자로 바꾸고 = 를 뺀 값
        assertEquals("UhD9xUnQy-wk5TBQkkvu9-YiT5izLo2BTTJRofTG-4g",
                SocialAuthService.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r7wW1gFWFwWr1M"));
    }

    @Test
    void 주소에_그대로_넣을_수_있는_43자() {
        String challenge = SocialAuthService.codeChallenge("a".repeat(64));
        assertEquals(43, challenge.length());
        assertTrue(challenge.matches("^[A-Za-z0-9_-]+$"));
    }
}

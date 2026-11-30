package com.greenproject.classway.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// 영상 주소 규칙이 프론트 toEmbedUrl과 같은지 확인 (DB 없이 돌아감)
class StudyServiceVideoUrlTest {

    @Test
    void 허용되는_주소() {
        assertTrue(StudyService.isAllowedVideoUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"));
        assertTrue(StudyService.isAllowedVideoUrl("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"));
        assertTrue(StudyService.isAllowedVideoUrl("https://youtu.be/dQw4w9WgXcQ?si=abc"));
        assertTrue(StudyService.isAllowedVideoUrl("https://vimeo.com/76979871"));
        assertTrue(StudyService.isAllowedVideoUrl("HTTPS://WWW.YOUTUBE.COM/watch?v=dQw4w9WgXcQ"));
        assertTrue(StudyService.isAllowedVideoUrl("https://vimeo.com/76979871/abc123def0"));
        assertTrue(StudyService.isAllowedVideoUrl("https://vimeo.com/76979871?h=abc123def0"));
    }

    @Test
    void 막히는_주소() {
        assertFalse(StudyService.isAllowedVideoUrl("https://drive.google.com/file/d/1aB"));
        assertFalse(StudyService.isAllowedVideoUrl("https://www.youtube.com/embed/dQw4w9WgXcQ"));
        assertFalse(StudyService.isAllowedVideoUrl("https://youtu.be/short"));
        assertFalse(StudyService.isAllowedVideoUrl("https://vimeo.com/channels/staffpicks"));
        assertFalse(StudyService.isAllowedVideoUrl("https://vimeo.com"));
        assertFalse(StudyService.isAllowedVideoUrl("https://evil.com/watch?v=dQw4w9WgXcQ"));
        assertFalse(StudyService.isAllowedVideoUrl("javascript:alert(1)"));
        assertFalse(StudyService.isAllowedVideoUrl("ftp://youtu.be/dQw4w9WgXcQ"));
        assertFalse(StudyService.isAllowedVideoUrl("유튜브 주소 아님"));
        assertFalse(StudyService.isAllowedVideoUrl("https://vimeo.com/76979871/abc/def"));
        assertFalse(StudyService.isAllowedVideoUrl("https://vimeo.com/76979871?h=a-b"));
    }
}
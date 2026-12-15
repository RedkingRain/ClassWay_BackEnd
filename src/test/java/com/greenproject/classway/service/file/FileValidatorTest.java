package com.greenproject.classway.service.file;

import com.greenproject.classway.exceptions.InvalidStateException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileValidatorTest {
    private final FileValidator validator = new FileValidator();

    @Test
    void rejectsHtmlDisguisedAsPng() {
        MockMultipartFile fakePng = new MockMultipartFile(
                "image",
                "xss.png",
                "image/png",
                "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)
        );

        assertThrows(InvalidStateException.class, () ->
                validator.validateImageFile(fakePng, 5 * 1024 * 1024, 100, "invalid"));
    }

    @Test
    void acceptsValidJpegEvenWithTrailingMetadata() {
        byte[] jpegWithTrailing = new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
                0x00, 0x10, 0x4A, 0x46, 0x49, 0x46,
                (byte) 0xFF, (byte) 0xD9, 0x00, 0x00
        };
        MockMultipartFile jpeg = new MockMultipartFile("image", "photo.jpg", "image/jpeg", jpegWithTrailing);

        validator.validateImageFile(jpeg, 5 * 1024 * 1024, 100, "invalid");
    }

    @Test
    void resolveSafeS3ContentTypeIgnoresClientHtmlOrSvg() {
        assertEquals(MediaType.IMAGE_JPEG_VALUE, FileValidator.resolveSafeS3ContentType("avatar.JPG"));
        assertEquals(MediaType.IMAGE_PNG_VALUE, FileValidator.resolveSafeS3ContentType("banner.png"));
        assertEquals(MediaType.APPLICATION_PDF_VALUE, FileValidator.resolveSafeS3ContentType("career.pdf"));
        assertEquals(MediaType.APPLICATION_OCTET_STREAM_VALUE, FileValidator.resolveSafeS3ContentType("evil.html"));
        assertEquals(MediaType.APPLICATION_OCTET_STREAM_VALUE, FileValidator.resolveSafeS3ContentType("evil.svg"));
    }

    @Test
    void resolveInlineOrAttachmentForcesAttachmentForNonWhitelistedTypes() {
        FileValidator.SafeDownloadHeaders htmlHeaders = FileValidator.resolveInlineOrAttachment(
                "payload.html", "text/html", true
        );
        assertEquals(MediaType.APPLICATION_OCTET_STREAM, htmlHeaders.mediaType());
        assertTrue(htmlHeaders.disposition().isAttachment());

        FileValidator.SafeDownloadHeaders pdfProfileHeaders = FileValidator.resolveInlineOrAttachment(
                "doc.pdf", "application/pdf", false
        );
        assertEquals(MediaType.APPLICATION_OCTET_STREAM, pdfProfileHeaders.mediaType());
        assertTrue(pdfProfileHeaders.disposition().isAttachment());

        FileValidator.SafeDownloadHeaders safePdfHeaders = FileValidator.resolveInlineOrAttachment(
                "career.pdf", "application/pdf", true
        );
        assertEquals(MediaType.APPLICATION_PDF, safePdfHeaders.mediaType());
        assertTrue(safePdfHeaders.disposition().isInline());
    }
}

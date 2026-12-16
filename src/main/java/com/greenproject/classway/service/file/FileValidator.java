package com.greenproject.classway.service.file;

import com.greenproject.classway.exceptions.InvalidStateException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * 파일 업로드 시 파일명·크기·확장자·매직바이트(시그니처)를 검증하고,
 * 저장·다운로드 시 서버가 확정한 안전한 MIME 타입을 제공하는 공통 검증기.
 */
@Component
public class FileValidator {
    public static final int DEFAULT_MAX_FILENAME_LENGTH = 100;

    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PDF_END = "%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] JPEG_HEADER = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_HEADER = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] ZIP_HEADER = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] ZIP_EMPTY_HEADER = {0x50, 0x4B, 0x05, 0x06};
    private static final byte[] OLE2_HEADER = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png");
    private static final Set<String> DOC_OR_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "pdf");
    private static final Set<String> STUDY_POST_EXTENSIONS = Set.of(
            "pdf", "jpg", "jpeg", "png", "zip", "pptx", "docx", "xlsx", "hwp", "txt"
    );

    public record SafeDownloadHeaders(MediaType mediaType, ContentDisposition disposition) {
    }

    public void validateImageFile(MultipartFile file, long maxBytes, int maxNameLength, String invalidMessage) {
        String ext = validateCommonAndGetExtension(file, maxBytes, maxNameLength, invalidMessage);
        if (!IMAGE_EXTENSIONS.contains(ext) || !matchesSignature(file, ext)) {
            throw new InvalidStateException(invalidMessage);
        }
    }

    public void validateDocumentOrImageFile(MultipartFile file, long maxBytes, int maxNameLength, String invalidMessage) {
        String ext = validateCommonAndGetExtension(file, maxBytes, maxNameLength, invalidMessage);
        if (!DOC_OR_IMAGE_EXTENSIONS.contains(ext) || !matchesSignature(file, ext)) {
            throw new InvalidStateException(invalidMessage);
        }
    }

    public void validateStudyPostFile(MultipartFile file, long maxBytes, int maxNameLength) {
        String ext = validateCommonAndGetExtension(file, maxBytes, maxNameLength, "파일 이름이 올바르지 않습니다.");
        if (!STUDY_POST_EXTENSIONS.contains(ext)) {
            throw new InvalidStateException("PDF, 이미지(JPG, PNG), ZIP, 문서(PPTX, DOCX, XLSX, HWP, TXT) 파일만 첨부할 수 있습니다.");
        }
        if (!matchesSignature(file, ext)) {
            throw new InvalidStateException("파일 형식이 손상되었거나 허용되지 않는 파일입니다.");
        }
    }

    /**
     * S3 업로드 시 클라이언트가 보낸 Content-Type을 신뢰하지 않고 확장자 기반 화이트리스트 MIME만 반환한다.
     */
    public static String resolveSafeS3ContentType(String filename) {
        String ext = extractExtension(filename);
        return switch (ext) {
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG_VALUE;
            case "png" -> MediaType.IMAGE_PNG_VALUE;
            case "pdf" -> MediaType.APPLICATION_PDF_VALUE;
            default -> MediaType.APPLICATION_OCTET_STREAM_VALUE;
        };
    }

    /**
     * 브라우저 inline 서빙 시 허용된 이미지/PDF가 아니면 강제로 application/octet-stream + attachment로 응답한다.
     */
    public static SafeDownloadHeaders resolveInlineOrAttachment(String filename, String detectedContentType, boolean allowPdf) {
        String safeFileName = (filename == null || filename.isBlank()) ? "file" : filename;
        String ext = extractExtension(safeFileName);

        MediaType allowedType = switch (ext) {
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            case "png" -> MediaType.IMAGE_PNG;
            case "pdf" -> allowPdf ? MediaType.APPLICATION_PDF : null;
            default -> null;
        };

        if (allowedType != null && allowedType.toString().equalsIgnoreCase(detectedContentType)) {
            return new SafeDownloadHeaders(
                    allowedType,
                    ContentDisposition.inline().filename(safeFileName, StandardCharsets.UTF_8).build()
            );
        }
        if (allowedType != null && detectedContentType == null) {
            return new SafeDownloadHeaders(
                    allowedType,
                    ContentDisposition.inline().filename(safeFileName, StandardCharsets.UTF_8).build()
            );
        }

        return new SafeDownloadHeaders(
                MediaType.APPLICATION_OCTET_STREAM,
                ContentDisposition.attachment().filename(safeFileName, StandardCharsets.UTF_8).build()
        );
    }

    private String validateCommonAndGetExtension(MultipartFile file, long maxBytes, int maxNameLength, String invalidMessage) {
        if (file == null || file.isEmpty()) {
            throw new InvalidStateException(invalidMessage);
        }
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > maxNameLength
                || name.contains("/") || name.contains("\\") || name.contains("..") || !name.contains(".")) {
            throw new InvalidStateException(invalidMessage);
        }
        if (file.getSize() > maxBytes) {
            throw new InvalidStateException(invalidMessage);
        }
        return extractExtension(name);
    }

    private static String extractExtension(String filename) {
        if (filename == null) {
            return "";
        }
        int dotIdx = filename.lastIndexOf('.');
        if (dotIdx < 0 || dotIdx == filename.length() - 1) {
            return "";
        }
        return filename.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
    }

    private boolean matchesSignature(MultipartFile file, String ext) {
        byte[] header = readHeader(file, 64);
        if (header.length == 0) {
            return false;
        }
        return switch (ext) {
            case "jpg", "jpeg" -> startsWith(header, JPEG_HEADER);
            case "png" -> startsWith(header, PNG_HEADER);
            case "pdf" -> isValidPdf(file, header);
            case "zip", "pptx", "docx", "xlsx" -> startsWith(header, ZIP_HEADER) || startsWith(header, ZIP_EMPTY_HEADER);
            case "hwp" -> startsWith(header, OLE2_HEADER) || startsWith(header, ZIP_HEADER);
            case "txt" -> isLikelyText(header);
            default -> false;
        };
    }

    private boolean isValidPdf(MultipartFile file, byte[] header) {
        if (!startsWith(header, PDF_HEADER) || header.length < 8
                || !isDigit(header[5]) || header[6] != '.' || !isDigit(header[7])) {
            return false;
        }
        byte[] tail = readTail(file, 1024);
        for (int index = tail.length - PDF_END.length; index >= 0; index--) {
            if (Arrays.equals(tail, index, index + PDF_END.length, PDF_END, 0, PDF_END.length)) {
                return true;
            }
        }
        return false;
    }

    private byte[] readHeader(MultipartFile file, int maxLen) {
        try (InputStream is = file.getInputStream()) {
            return is.readNBytes(maxLen);
        } catch (IOException e) {
            throw new InvalidStateException("업로드 파일을 읽을 수 없습니다.");
        }
    }

    private byte[] readTail(MultipartFile file, int tailLen) {
        long size = file.getSize();
        long skipBytes = Math.max(0L, size - tailLen);
        try (InputStream is = file.getInputStream()) {
            long skipped = 0;
            while (skipped < skipBytes) {
                long n = is.skip(skipBytes - skipped);
                if (n <= 0) {
                    if (is.read() == -1) break;
                    skipped++;
                } else {
                    skipped += n;
                }
            }
            return is.readAllBytes();
        } catch (IOException e) {
            throw new InvalidStateException("업로드 파일을 읽을 수 없습니다.");
        }
    }

    private boolean startsWith(byte[] bytes, byte[] signature) {
        return bytes.length >= signature.length
                && Arrays.equals(bytes, 0, signature.length, signature, 0, signature.length);
    }

    private boolean isDigit(byte value) {
        return value >= '0' && value <= '9';
    }

    private boolean isLikelyText(byte[] header) {
        for (byte b : header) {
            if (b == 0x00) {
                return false;
            }
        }
        return true;
    }
}

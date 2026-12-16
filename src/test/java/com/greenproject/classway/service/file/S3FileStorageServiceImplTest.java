package com.greenproject.classway.service.file;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class S3FileStorageServiceImplTest {

    @Test
    void storeFilesIgnoresClientHtmlContentTypeAndUsesWhitelistMime() {
        S3Client s3Client = mock(S3Client.class);
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        S3FileStorageServiceImpl service = new S3FileStorageServiceImpl(s3Client, "test-bucket", "");

        MockMultipartFile spoofedPng = new MockMultipartFile(
                "file",
                "avatar.png",
                "text/html",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47}
        );
        MockMultipartFile htmlFile = new MockMultipartFile(
                "file",
                "payload.html",
                "text/html",
                "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)
        );

        service.storeFiles(List.of(spoofedPng), "public/profile");
        service.storeFiles(List.of(htmlFile), "public/profile");

        ArgumentCaptor<PutObjectRequest> captor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client, org.mockito.Mockito.times(2)).putObject(captor.capture(), any(RequestBody.class));

        List<PutObjectRequest> requests = captor.getAllValues();
        assertEquals("image/png", requests.get(0).contentType());
        assertEquals("application/octet-stream", requests.get(1).contentType());
    }
}

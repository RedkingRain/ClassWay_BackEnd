package com.greenproject.classway.service.file;

import com.greenproject.classway.exceptions.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 운영(prod) 프로필에서 사용하는 AWS S3 기반 파일 저장소 구현체.
 * - public/... 접두사는 브라우저에서 직접 조회 가능한 URL을 반환한다.
 * - private/... 접두사는 S3 Key만 반환하여 다운로드 API(loadFile)를 통해서만 접근한다.
 */
@Service
@Primary
@Profile("prod")
public class S3FileStorageServiceImpl implements FileStorageService {

    private final S3Client s3Client;
    private final String bucket;
    private final String endpoint;

    public S3FileStorageServiceImpl(
            S3Client s3Client,
            @Value("${aws.s3.bucket}") String bucket,
            @Value("${aws.s3.endpoint:}") String endpoint
    ) {
        this.s3Client = s3Client;
        this.bucket = bucket;
        this.endpoint = endpoint == null ? "" : endpoint.replaceAll("/+$", "");
    }

    @Override
    public List<String> storeFiles(List<MultipartFile> files) {
        return storeFiles(files, "private");
    }

    @Override
    public List<String> storeFiles(List<MultipartFile> files, String directory) {
        List<String> results = new ArrayList<>();
        if (files == null || files.isEmpty()) {
            return results;
        }

        String prefix = normalizePrefix(directory);
        boolean isPublic = prefix.startsWith("public/");

        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;

            String originalName = extractSafeFileName(file.getOriginalFilename());
            String key = prefix + UUID.randomUUID() + "_" + originalName;
            String contentType = file.getContentType() != null
                    ? file.getContentType()
                    : "application/octet-stream";

            try {
                PutObjectRequest putRequest = PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .contentLength(file.getSize())
                        .build();

                s3Client.putObject(putRequest, RequestBody.fromInputStream(file.getInputStream(), file.getSize()));
                results.add(isPublic ? toPublicUrl(key) : key);
            } catch (IOException e) {
                throw new RuntimeException("S3 파일 업로드 실패: " + originalName, e);
            }
        }
        return results;
    }

    @Override
    public Resource loadFile(String path) {
        if (path == null || path.isBlank()) {
            throw new ResourceNotFoundException("파일을 찾을 수 없습니다.");
        }

        String key = extractKey(path);
        String filename = key.contains("/") ? key.substring(key.lastIndexOf('/') + 1) : key;

        try {
            ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(
                    GetObjectRequest.builder()
                            .bucket(bucket)
                            .key(key)
                            .build()
            );

            return new ByteArrayResource(objectBytes.asByteArray()) {
                @Override
                public String getFilename() {
                    return filename;
                }
            };
        } catch (NoSuchKeyException e) {
            throw new ResourceNotFoundException("파일을 찾을 수 없습니다.");
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new ResourceNotFoundException("파일을 찾을 수 없습니다.");
            }
            throw e;
        }
    }

    private String normalizePrefix(String directory) {
        if (directory == null || directory.isBlank()) {
            return "private/";
        }
        String clean = directory.replace("\\", "/").replaceAll("^/+|/+$", "");
        return clean.isEmpty() ? "private/" : clean + "/";
    }

    private String extractSafeFileName(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return "file";
        }
        return Paths.get(originalFilename).getFileName().toString();
    }

    private String toPublicUrl(String key) {
        if (!endpoint.isBlank()) {
            return endpoint + "/" + bucket + "/" + key;
        }
        return "https://" + bucket + ".s3.ap-northeast-2.amazonaws.com/" + key;
    }

    private String extractKey(String path) {
        if (path.startsWith("http://") || path.startsWith("https://")) {
            String uriPath = URI.create(path).getPath().replaceFirst("^/+", "");
            if (uriPath.startsWith(bucket + "/")) {
                return uriPath.substring(bucket.length() + 1);
            }
            return uriPath;
        }
        return path.replaceFirst("^/+", "");
    }
}

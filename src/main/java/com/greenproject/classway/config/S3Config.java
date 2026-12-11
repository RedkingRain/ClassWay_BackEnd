package com.greenproject.classway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

import java.net.URI;

/**
 * 운영(prod) 프로필에서 사용할 AWS S3Client 빈 설정.
 * - 운영 ECS 환경에서는 aws.s3.endpoint를 비워 IAM Task Role로 자동 인증한다.
 * - 로컬 Docker(LocalStack) 테스트 시에만 aws.s3.endpoint를 지정해 엔드포인트를 덮어쓴다.
 */
@Configuration
@Profile("prod")
public class S3Config {

    @Bean
    public S3Client s3Client(@Value("${aws.s3.endpoint:}") String endpoint) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.AP_NORTHEAST_2);

        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint))
                    .forcePathStyle(true)
                    .credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("test", "test")
                    ));
        }

        return builder.build();
    }
}

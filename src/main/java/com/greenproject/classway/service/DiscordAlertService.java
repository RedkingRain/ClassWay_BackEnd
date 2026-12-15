package com.greenproject.classway.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class DiscordAlertService {
    private static final int MAX_ATTEMPTS = 3;

    private final RestClient restClient = createRestClient();

    @Value("${DISCORD_WEBHOOK_URL:}")
    private String webhookUrl;

    private static RestClient createRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(factory).build();
    }

    public boolean isEnabled() {
        return !webhookUrl.isBlank();
    }

    // 성공했을 때만 true
    public boolean send(String alarmName, Map<String, Object> embed) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                restClient.post()
                        .uri(webhookUrl)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("embeds", List.of(embed)))
                        .retrieve()
                        .toBodilessEntity();
                return true;
            } catch (HttpServerErrorException | HttpClientErrorException.TooManyRequests | ResourceAccessException e) {
                // 예외 원문에는 웹훅 주소가 들어 있을 수 있어 오류 종류만 남김
                log.warn("디스코드 알람 전송 실패 - alarm={}, attempt={}, error={}",
                        alarmName, attempt, e.getClass().getSimpleName());
            } catch (RestClientException | IllegalArgumentException e) {
                // 주소가 틀린 경우 등은 다시 보내도 똑같이 실패함
                log.error("디스코드 알람 전송 불가 - alarm={}, error={}", alarmName, e.getClass().getSimpleName());
                return false;
            }
            if (attempt < MAX_ATTEMPTS && !waitOneSecond()) {
                return false;
            }
        }
        log.error("디스코드 알람 전송 포기 - alarm={}", alarmName);
        return false;
    }

    private boolean waitOneSecond() {
        try {
            Thread.sleep(1000);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
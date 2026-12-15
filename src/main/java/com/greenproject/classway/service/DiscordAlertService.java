package com.greenproject.classway.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Slf4j
@Service
public class DiscordAlertService {
    private static final int MAX_ATTEMPTS = 3;
    private static final long MAX_RETRY_WAIT_SECONDS = 10;

    private final RestClient restClient = createRestClient();
    // 예약 작업 스레드(주문 만료, 환불 재시도와 같이 씀)가 디스코드 응답을 기다리지 않게 전송은 따로 처리
    private final ExecutorService sender = Executors.newSingleThreadExecutor();

    // 디스코드가 기다리라고 한 시각, 그 전에는 다른 알람도 보내지 않음 (계속 보내면 제한이 더 길어짐)
    private volatile Instant blockedUntil = Instant.MIN;

    // 웹훅이 지워졌거나 주소가 틀리면 다시 보내도 소용없고, 계속 보내면 디스코드가 접속을 막음 (설정을 고치고 재시작하면 풀림)
    private volatile boolean webhookBroken = false;

    @Value("${DISCORD_WEBHOOK_URL:}")
    private String webhookUrl;

    private static RestClient createRestClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(factory).build();
    }

    public boolean isEnabled() {
        return !webhookUrl.isBlank() && !webhookBroken;
    }

    // 바로 돌아오고, 전송이 끝나면 성공 여부(true, false)가 채워짐
    public CompletableFuture<Boolean> sendAsync(String alarmName, Map<String, Object> embed) {
        return CompletableFuture.supplyAsync(() -> send(alarmName, embed), sender);
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }

    // 성공했을 때만 true
    public boolean send(String alarmName, Map<String, Object> embed) {
        if (webhookBroken) {
            return false;
        }
        if (Instant.now().isBefore(blockedUntil)) {
            log.warn("디스코드 전송 제한 중이라 미룸 - alarm={}", alarmName);
            return false;
        }
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long waitSeconds = 1;
            try {
                restClient.post()
                        .uri(webhookUri())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("embeds", List.of(embed)))
                        .retrieve()
                        .toBodilessEntity();
                return true;
            } catch (HttpClientErrorException.TooManyRequests e) {
                waitSeconds = retryAfterSeconds(e.getResponseHeaders());
                blockedUntil = Instant.now().plusSeconds(waitSeconds);
                log.warn("디스코드 알람 전송 제한 - alarm={}, attempt={}, retryAfter={}s", alarmName, attempt, waitSeconds);
            } catch (HttpClientErrorException.NotFound | HttpClientErrorException.Unauthorized
                     | HttpClientErrorException.Forbidden e) {
                webhookBroken = true;
                log.error("디스코드 웹훅 주소 확인 필요, 알람 중단 - alarm={}, error={}", alarmName, e.getClass().getSimpleName());
                return false;
            } catch (HttpServerErrorException | ResourceAccessException e) {
                log.warn("디스코드 알람 전송 실패 - alarm={}, attempt={}, error={}",
                        alarmName, attempt, e.getClass().getSimpleName());
            } catch (RestClientException | IllegalArgumentException e) {
                log.error("디스코드 알람 전송 불가 - alarm={}, error={}", alarmName, e.getClass().getSimpleName());
                return false;
            }
            if (attempt == MAX_ATTEMPTS) {
                break;
            }
            if (waitSeconds > MAX_RETRY_WAIT_SECONDS) {
                log.error("디스코드 알람 전송 미룸 - alarm={}, retryAfter={}s", alarmName, waitSeconds);
                return false;
            }
            if (!sleep(waitSeconds)) {
                return false;
            }
        }
        log.error("디스코드 알람 전송 포기 - alarm={}", alarmName);
        return false;
    }

    // wait=true 디스코드가 메시지를 저장한 뒤 응답함
    private URI webhookUri() {
        return UriComponentsBuilder.fromUriString(webhookUrl).replaceQueryParam("wait", true).build().toUri();
    }

    // 디스코드가 알려 준 대기 시간(초)을 따르고, 값이 없거나 이상하면 1초
    private long retryAfterSeconds(HttpHeaders headers) {
        String retryAfter = headers == null ? null : headers.getFirst("Retry-After");
        if (retryAfter == null) {
            return 1;
        }
        try {
            return Math.max(1, (long) Math.ceil(Double.parseDouble(retryAfter)));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private boolean sleep(long seconds) {
        try {
            Thread.sleep(seconds * 1000);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
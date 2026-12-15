package com.greenproject.classway.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class DiscordAlertServiceTest {
    private static final Map<String, Object> EMBED = Map.of("title", "테스트");

    private final DiscordAlertService service = new DiscordAlertService();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;
    private int[] statuses;
    private String lastBody;
    private String lastQuery;
    private String retryAfter;

    @BeforeEach
    void startFakeDiscord() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            lastBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastQuery = exchange.getRequestURI().getQuery();
            if (retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(statuses[calls.getAndIncrement()], -1);
            exchange.close();
        });
        server.start();
        ReflectionTestUtils.setField(service, "webhookUrl",
                "http://localhost:" + server.getAddress().getPort() + "/webhooks/1/secret-token");
    }

    @AfterEach
    void stopFakeDiscord() {
        server.stop(0);
    }

    @Test
    @DisplayName("일시적인 실패는 다시 보내서 성공함")
    void retryTemporaryFailure() {
        statuses = new int[]{500, 429, 204};
        assertThat(service.send("CPU", EMBED)).isTrue();
        assertThat(calls.get()).isEqualTo(3);
        assertThat(lastBody).isEqualTo("{\"embeds\":[{\"title\":\"테스트\"}]}");
        assertThat(lastQuery).isEqualTo("wait=true");
    }

    @Test
    @DisplayName("3번 모두 실패하면 멈춤")
    void stopAfterThreeFailures() {
        statuses = new int[]{500, 500, 500};
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("디스코드가 오래(60초) 기다리라고 하면 이번 전송은 포기")
    void giveUpWhenRetryAfterTooLong() {
        statuses = new int[]{429};
        retryAfter = "60";
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("기다리라고 한 시간 동안은 다른 알람도 디스코드에 보내지 않음")
    void holdOtherAlarmsWhileRateLimited() {
        statuses = new int[]{429};
        retryAfter = "65";
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(service.send("5XX", EMBED)).isFalse();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("웹훅 주소에 wait가 있어도 wait=true 하나로 바꿈")
    void replaceWaitParam() {
        statuses = new int[]{200};
        ReflectionTestUtils.setField(service, "webhookUrl",
                "http://localhost:" + server.getAddress().getPort() + "/webhooks/1/secret-token?wait=false");
        assertThat(service.send("CPU", EMBED)).isTrue();
        assertThat(lastQuery).isEqualTo("wait=true");
    }

    @Test
    @DisplayName("웹훅 토큰이 틀리면(401) 알람을 멈춤")
    void stopWhenUnauthorized() {
        statuses = new int[]{401};
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(calls.get()).isEqualTo(1);
        assertThat(service.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("비동기 전송도 성공 여부를 돌려줌")
    void sendAsyncReturnsResult() throws Exception {
        statuses = new int[]{200};
        assertThat(service.sendAsync("CPU", EMBED).get()).isTrue();
    }

    @Test
    @DisplayName("잘못된 주소(404)는 다시 보내지 않음")
    void noRetryWhenNotFound() {
        statuses = new int[]{404};
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(service.send("5XX", EMBED)).isFalse();
        assertThat(calls.get()).isEqualTo(1);
        assertThat(service.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("연결 실패 로그에 웹훅 주소가 남지 않음")
    void hideWebhookUrlInLog(CapturedOutput output) {
        server.stop(0);
        assertThat(service.send("CPU", EMBED)).isFalse();
        assertThat(output).contains("ResourceAccessException").doesNotContain("secret-token");
    }
}
package com.greenproject.classway.scheduler;

import com.greenproject.classway.service.DiscordAlertService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ServerMonitorSchedulerTest {
    private static final Instant START = Instant.parse("2026-12-14T00:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final DiscordAlertService discord = mock(DiscordAlertService.class);
    private final AtomicReference<Double> cpu = new AtomicReference<>(0.1);
    private ServerMonitorScheduler scheduler;

    @BeforeEach
    void setUp() {
        registry.gauge("system.cpu.usage", cpu, AtomicReference::get);
        when(discord.send(anyString(), any())).thenReturn(true);
        scheduler = new ServerMonitorScheduler(registry, discord);
    }

    @Test
    @DisplayName("CPU는 3번 연속 넘어야 보내고, 중간에 내려가면 다시 셈")
    void cpuStreak() {
        cpu.set(0.9);
        checkAt(0);
        checkAt(1);
        cpu.set(0.1);
        checkAt(2);
        cpu.set(0.9);
        checkAt(3);
        checkAt(4);
        verify(discord, never()).send(anyString(), any());

        checkAt(5);
        verify(discord).send(eq("CPU"), any());
    }

    @Test
    @DisplayName("계속 이상이면 30분 뒤에 다시 보냄")
    void resendAfter30Minutes() {
        cpu.set(0.9);
        for (int minute = 0; minute <= 31; minute++) {
            checkAt(minute);
        }
        verify(discord, times(1)).send(eq("CPU"), any());

        checkAt(32);
        verify(discord, times(2)).send(eq("CPU"), any());
    }

    @Test
    @DisplayName("전송에 실패하면 시각을 기록하지 않아 다음 검사에서 다시 보냄")
    void retryNextCheckWhenFailed() {
        when(discord.send(eq("CPU"), any())).thenReturn(false, true);
        cpu.set(0.9);
        for (int minute = 0; minute <= 5; minute++) {
            checkAt(minute);
        }
        verify(discord, times(2)).send(eq("CPU"), any());
    }

    @Test
    @DisplayName("5xx는 새로 늘어난 5건부터 보내고, 헬스체크와 404는 세지 않음")
    void countOnlyNewServerErrors() {
        record("/classes", "500", 4);
        record("/classes", "404", 10);
        record("/actuator/health", "503", 10);
        checkAt(0);
        checkAt(1);
        verify(discord, never()).send(anyString(), any());

        record("/classes", "500", 5);
        checkAt(2);
        verify(discord).send(eq("5XX"), any());
    }

    @Test
    @DisplayName("1분 요청이 600건을 넘으면 보냄")
    void traffic() {
        record("/classes", "200", 600);
        checkAt(0);
        verify(discord, never()).send(anyString(), any());

        record("/classes", "200", 601);
        checkAt(1);
        verify(discord).send(eq("TRAFFIC"), any());
    }

    @Test
    @DisplayName("트래픽 카드에 최근 1분 동안 많이 늘어난 주소가 많은 순서로 나옴")
    @SuppressWarnings("unchecked")
    void topPathsInEmbed() {
        record("GET", "/classes", "200", 500);
        checkAt(0);

        record("GET", "/classes", "200", 100);
        record("GET", "/classes/{classId}", "200", 500);
        record("POST", "/auth/login", "401", 50);
        record("GET", "UNKNOWN", "401", 10);
        record("GET", "/categories", "200", 1);
        checkAt(1);

        ArgumentCaptor<Map<String, Object>> embed = ArgumentCaptor.forClass(Map.class);
        verify(discord).send(eq("TRAFFIC"), embed.capture());
        assertThat(embed.getValue().get("description").toString()).contains("661건");
        String paths = embed.getValue().get("fields").toString();
        assertThat(paths).contains("1. `GET /classes/{classId}` 500건", "2. `GET /classes` 100건",
                "3. `POST /auth/login` 50건").doesNotContain("/categories");
    }

    private void checkAt(int minute) {
        scheduler.check(START.plus(Duration.ofMinutes(minute)));
    }

    private void record(String uri, String status, int count) {
        record("GET", uri, status, count);
    }

    private void record(String method, String uri, String status, int count) {
        for (int i = 0; i < count; i++) {
            registry.timer("http.server.requests", "method", method, "uri", uri, "status", status)
                    .record(Duration.ofMillis(1));
        }
    }
}
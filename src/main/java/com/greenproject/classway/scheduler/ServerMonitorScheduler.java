package com.greenproject.classway.scheduler;

import com.greenproject.classway.service.DiscordAlertService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class ServerMonitorScheduler {
    private static final double CPU_LIMIT = 80;      // CPU 사용률 기준 (%)
    private static final double MEMORY_LIMIT = 85;   // 자바 메모리 사용률 기준 (%)
    private static final int STREAK_LIMIT = 3;       // CPU, 메모리는 3번 연속 넘어야 알람
    private static final long REQUEST_LIMIT = 600;   // 1분 요청 수 기준 (초과하면 알람)
    private static final long ERROR_LIMIT = 5;       // 1분 서버 오류(5xx) 수 기준 (이상이면 알람)
    private static final Duration RESEND_INTERVAL = Duration.ofMinutes(30); // 같은 알람을 다시 보내는 간격
    private static final int TOP_PATH_COUNT = 3;     // 카드에 보여 줄 주소 개수
    private static final int RED = 0xE74C3C;         // 카드 왼쪽 줄 색

    private final MeterRegistry meterRegistry;
    private final DiscordAlertService discordAlertService;

    @Value("${HOSTNAME:local test}")
    private String serverName;

    // 전송 결과는 다른 스레드에서 기록해서 여러 스레드가 같이 써도 되는 Map 사용
    private final Map<String, Instant> lastSentAt = new ConcurrentHashMap<>();
    // 디스코드가 느릴 때 같은 알람이 겹쳐 쌓이지 않게 전송 중인 알람을 표시
    private final Set<String> sending = ConcurrentHashMap.newKeySet();
    private Instant previousCheckAt;
    // 오류 건수는 한 번 세면 다음 검사에서 다시 안 세서, 전송에 실패한 5xx 알람은 남겨 두고 다시 보냄
    private volatile Map<String, Object> unsentErrorAlert;
    private RequestCounts previousCounts = new RequestCounts(Map.of(), Map.of());
    private int cpuStreak = 0;
    private int memoryStreak = 0;

    // 서버마다 자기 상태를 봐야 해서 @SchedulerLock을 붙이지 않음
    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void monitor() {
        if (discordAlertService.isEnabled()) {
            check(Instant.now());
        }
    }

    void check(Instant now) {
        double cpu = readPercent("system.cpu.usage");
        // GC 후에도 남아 있는 자바 메모리의 비율
        double memory = readPercent("jvm.memory.usage.after.gc");
        cpuStreak = cpu >= CPU_LIMIT ? cpuStreak + 1 : 0;
        memoryStreak = memory >= MEMORY_LIMIT ? memoryStreak + 1 : 0;

        // actuator는 서버가 켜진 뒤의 합계만 알려줘서, 지난 검사 때 값을 빼야 최근 수가 나옴
        RequestCounts currentCounts = countRequests();
        Map<String, Long> recentRequests = subtract(currentCounts.requests(), previousCounts.requests());
        Map<String, Long> recentErrors = subtract(currentCounts.errors(), previousCounts.errors());

        // 다른 예약 작업 때문에 검사가 밀릴 수 있어서, 실제로 지난 시간(밀리초까지)으로 1분당 수를 구함
        double elapsedSeconds = 60.0;
        if (previousCheckAt != null) {
            long elapsedMillis = Duration.between(previousCheckAt, now).toMillis();
            elapsedSeconds = Math.max(1, elapsedMillis) / 1000.0;
        }

        previousCounts = currentCounts;
        previousCheckAt = now;

        checkResourceAlerts(cpu, memory, recentRequests, now);
        checkHttpAlerts(elapsedSeconds, recentRequests, recentErrors, now);
    }

    private void checkResourceAlerts(
            double cpu, double memory, Map<String, Long> recentRequests, Instant now) {
        if (cpuStreak >= STREAK_LIMIT) {
            alert("CPU", "CPU 과부하",
                    "CPU 사용률 **" + Math.round(cpu) + "%** (기준 " + Math.round(CPU_LIMIT) + "%)",
                    topPaths(recentRequests),
                    "위 주소가 평소보다 많은지 확인, 서버 로그에서 오래 걸린 요청 찾기", now);
        }

        if (memoryStreak >= STREAK_LIMIT) {
            alert("MEMORY", "메모리 부족",
                    "메모리 사용률 **" + Math.round(memory) + "%** (기준 " + Math.round(MEMORY_LIMIT) + "%)",
                    topPaths(recentRequests),
                    "서버 로그에서 OutOfMemoryError 찾기, 위 주소 중 목록을 크게 불러오는 곳 확인", now);
        }
    }

    private void checkHttpAlerts(
            double elapsedSeconds, Map<String, Long> recentRequests,
            Map<String, Long> recentErrors, Instant now) {
        double requestPerMinute = sum(recentRequests) * 60.0 / elapsedSeconds;
        // 오류는 1분당으로 나누면 마지막 1분에 몰린 오류를 놓칠 수 있어서, 지난 검사 이후 건수를 그대로 셈
        long errorTotal = sum(recentErrors);

        if (requestPerMinute > REQUEST_LIMIT) {
            alert("TRAFFIC", "트래픽 급증",
                    "1분당 요청 **" + Math.round(requestPerMinute) + "건** (기준 " + REQUEST_LIMIT + "건)",
                    topPaths(recentRequests),
                    "1위 주소가 공격인지 확인 (Cloudflare 보안 이벤트 접속 IP 확인)", now);
        }

        if (errorTotal >= ERROR_LIMIT) {
            alert("5XX", "서버 오류 증가",
                    "최근 " + Math.round(elapsedSeconds) + "초 서버 오류 **" + errorTotal + "건** (기준 " + ERROR_LIMIT + "건)",
                    topPaths(recentErrors),
                    "서버 로그에서 위 주소의 ERROR 찾기", now);
        } else {
            Map<String, Object> pendingErrorAlert = unsentErrorAlert;
            if (pendingErrorAlert != null) {
                send("5XX", pendingErrorAlert, now);
            }
        }
    }

    private void alert(String alarmName, String title, String status, String paths, String action, Instant now) {
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(field("많이 호출된 주소 (지난 검사 이후)", paths, false));
        fields.add(field("확인할 것", action, false));
        fields.add(field("서버", serverName, true));

        Map<String, Object> embed = new LinkedHashMap<>();
        embed.put("title", "🚨 " + title);
        embed.put("description", status);
        embed.put("color", RED);
        embed.put("fields", fields);
        embed.put("timestamp", now.toString());
        send(alarmName, embed, now);
    }

    private void send(String alarmName, Map<String, Object> embed, Instant now) {
        // 전송 자리를 먼저 잡아야, 이전 전송이 그사이 끝나도 오래된 발송 시각으로 판단하지 않음
        if (!sending.add(alarmName)) {
            return;
        }
        Instant last = lastSentAt.get(alarmName);
        if (last != null && now.isBefore(last.plus(RESEND_INTERVAL))) {
            sending.remove(alarmName);
            return;
        }
        discordAlertService.sendAsync(alarmName, embed).whenComplete((sent, error) -> {
            boolean success = Boolean.TRUE.equals(sent);
            if (success) {
                lastSentAt.put(alarmName, now);
            }
            if ("5XX".equals(alarmName)) {
                unsentErrorAlert = success ? null : embed;
            }
            sending.remove(alarmName);
        });
    }

    private Map<String, Object> field(String name, String value, boolean inline) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", name);
        field.put("value", value);
        field.put("inline", inline);
        return field;
    }

    private double readPercent(String meterName) {
        Gauge gauge = meterRegistry.find(meterName).gauge();
        return gauge == null ? 0 : gauge.value() * 100;
    }

    // 키는 "GET /classes/{classId}"처럼 방식 + 주소 모양 (번호가 달라도 같은 주소로 셈)
    private RequestCounts countRequests() {
        Map<String, Long> requests = new HashMap<>();
        Map<String, Long> errors = new HashMap<>();

        for (Timer timer : meterRegistry.find("http.server.requests").timers()) {
            String uri = timer.getId().getTag("uri");
            // ALB가 계속 보내는 확인용 요청이라 실제 트래픽이 아님
            if ("/actuator/health".equals(uri)) {
                continue;
            }

            String path = timer.getId().getTag("method") + " " + uri;
            long count = timer.count();
            requests.put(path, requests.getOrDefault(path, 0L) + count);

            String status = timer.getId().getTag("status");
            if (status != null && status.startsWith("5")) {
                errors.put(path, errors.getOrDefault(path, 0L) + count);
            }
        }

        return new RequestCounts(requests, errors);
    }

    private record RequestCounts(Map<String, Long> requests, Map<String, Long> errors) {
    }

    private Map<String, Long> subtract(Map<String, Long> current, Map<String, Long> previous) {
        Map<String, Long> result = new HashMap<>();
        for (Map.Entry<String, Long> entry : current.entrySet()) {
            long diff = entry.getValue() - previous.getOrDefault(entry.getKey(), 0L);
            if (diff > 0) {
                result.put(entry.getKey(), diff);
            }
        }
        return result;
    }

    private long sum(Map<String, Long> counts) {
        long total = 0;
        for (long count : counts.values()) {
            total += count;
        }
        return total;
    }

    private String topPaths(Map<String, Long> counts) {
        if (counts.isEmpty()) {
            return "최근 1분 요청 없음";
        }
        List<Map.Entry<String, Long>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));

        StringBuilder text = new StringBuilder();
        for (int i = 0; i < entries.size() && i < TOP_PATH_COUNT; i++) {
            Map.Entry<String, Long> entry = entries.get(i);
            text.append(i + 1).append(". `").append(entry.getKey()).append("` ")
                    .append(entry.getValue()).append("건").append(pathHint(entry.getKey())).append("\n");
        }
        return text.toString();
    }

    // 주소 대신 actuator가 붙이는 이름이라 뜻을 같이 보여 줌
    private String pathHint(String path) {
        if (path.endsWith(" UNKNOWN")) {
            return " (주소 확인 불가: 로그인 거절, 지원 안 하는 방식 등)";
        }
        if (path.endsWith(" /**")) {
            return " (없는 주소)";
        }
        return "";
    }
}
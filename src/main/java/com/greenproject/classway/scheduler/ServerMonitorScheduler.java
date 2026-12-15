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

    // 배포 중이나 서버를 늘렸을 때 어느 서버인지 구분 (도커가 컨테이너 번호를 넣어 줌)
    @Value("${HOSTNAME:local}")
    private String serverName;

    private final Map<String, Instant> lastSentAt = new HashMap<>();
    private Map<String, Long> previousRequests = new HashMap<>();
    private Map<String, Long> previousErrors = new HashMap<>();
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
        // 자바는 평소에도 메모리를 채웠다 비워서, 정리(GC) 후에도 남은 양을 봄
        double memory = readPercent("jvm.memory.usage.after.gc");
        cpuStreak = cpu > CPU_LIMIT ? cpuStreak + 1 : 0;
        memoryStreak = memory > MEMORY_LIMIT ? memoryStreak + 1 : 0;

        // actuator는 서버가 켜진 뒤의 합계만 알려줘서, 1분 전 값을 빼야 최근 1분 수가 나옴
        Map<String, Long> requests = countByPath(false);
        Map<String, Long> errors = countByPath(true);
        Map<String, Long> newRequests = subtract(requests, previousRequests);
        Map<String, Long> newErrors = subtract(errors, previousErrors);
        previousRequests = requests;
        previousErrors = errors;
        long requestTotal = sum(newRequests);
        long errorTotal = sum(newErrors);

        if (cpuStreak >= STREAK_LIMIT) {
            alert("CPU", "CPU 과부하",
                    "CPU 사용률 **" + Math.round(cpu) + "%** (기준 " + Math.round(CPU_LIMIT) + "%)",
                    topPaths(newRequests),
                    "위 주소가 평소보다 많은지 확인, 서버 로그에서 오래 걸린 요청 찾기", now);
        }
        if (memoryStreak >= STREAK_LIMIT) {
            alert("MEMORY", "메모리 부족",
                    "메모리 사용률 **" + Math.round(memory) + "%** (기준 " + Math.round(MEMORY_LIMIT) + "%)",
                    topPaths(newRequests),
                    "서버 로그에서 OutOfMemoryError 찾기, 위 주소 중 목록을 크게 불러오는 곳 확인", now);
        }
        if (requestTotal > REQUEST_LIMIT) {
            alert("TRAFFIC", "트래픽 급증",
                    "최근 1분 요청 **" + requestTotal + "건** (기준 " + REQUEST_LIMIT + "건)",
                    topPaths(newRequests),
                    "1위 주소가 공격인지 확인 (Cloudflare 보안 이벤트 접속 IP 확인)", now);
        }
        if (errorTotal >= ERROR_LIMIT) {
            alert("5XX", "서버 오류 증가",
                    "최근 1분 서버 오류 **" + errorTotal + "건** (기준 " + ERROR_LIMIT + "건)",
                    topPaths(newErrors),
                    "서버 로그에서 위 주소의 ERROR 찾기", now);
        }
    }

    private void alert(String alarmName, String title, String status, String paths, String action, Instant now) {
        Instant last = lastSentAt.get(alarmName);
        if (last != null && now.isBefore(last.plus(RESEND_INTERVAL))) {
            return;
        }
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(field("많이 호출된 주소 (최근 1분)", paths, false));
        fields.add(field("확인할 것", action, false));
        fields.add(field("서버", serverName, true));

        Map<String, Object> embed = new LinkedHashMap<>();
        embed.put("title", "🚨 " + title);
        embed.put("description", status);
        embed.put("color", RED);
        embed.put("fields", fields);
        // 디스코드가 보는 사람의 시간대(한국 시간)로 바꿔서 보여 줌
        embed.put("timestamp", now.toString());

        if (discordAlertService.send(alarmName, embed)) {
            lastSentAt.put(alarmName, now);
        }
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
    private Map<String, Long> countByPath(boolean onlyErrors) {
        Map<String, Long> counts = new HashMap<>();
        for (Timer timer : meterRegistry.find("http.server.requests").timers()) {
            String uri = timer.getId().getTag("uri");
            // ALB가 계속 보내는 확인용 요청이라 실제 트래픽이 아님
            if ("/actuator/health".equals(uri)) {
                continue;
            }
            String status = timer.getId().getTag("status");
            if (onlyErrors && (status == null || !status.startsWith("5"))) {
                continue;
            }
            String path = timer.getId().getTag("method") + " " + uri;
            counts.put(path, counts.getOrDefault(path, 0L) + timer.count());
        }
        return counts;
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
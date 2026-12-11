package com.greenproject.classway.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record OperationsStatisticsResponse(LocalDate from, LocalDate to,
                                           Map<String, Metric> metrics, List<Day> chart,
                                           List<Breakdown> members, List<Breakdown> categories,
                                           List<ClassRow> classes, List<ClassOption> classOptions, List<Action> actions,
                                           List<Upcoming> upcoming) {
    public record Metric(long value, long previous) {}
    public record Day(LocalDate date, long reservations, long revenue) {}
    public record Breakdown(String name, long count) {}
    public record ClassRow(Integer classId, String title, String classType,
                           long reservations, long learners, long revenue) {}
    public record ClassOption(Integer classId, String title) {}
    public record Action(String key, long count, String detail, String path) {}
    public record Upcoming(Integer classId, String title, LocalDateTime startAt,
                           int reserved, int capacity) {}
}

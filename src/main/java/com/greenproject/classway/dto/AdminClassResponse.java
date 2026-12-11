package com.greenproject.classway.dto;

import com.greenproject.classway.global.ClassStatus;
import com.greenproject.classway.global.ClassType;
import java.util.List;

public record AdminClassResponse(long totalCount, int totalPages, int currentPage,
                                 List<CategoryItem> categories, List<ClassItem> classes) {
    public record CategoryItem(Integer categoryId, String name) {}

    public record ClassItem(Integer classId, String title, String thumbnailUrl,
                            ClassType classType, String tutorName, String categoryName,
                            ClassStatus status, long reservationCount, long upcomingReservationCount) {}
}

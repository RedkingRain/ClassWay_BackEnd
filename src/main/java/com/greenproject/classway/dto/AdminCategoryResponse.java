package com.greenproject.classway.dto;

import java.util.List;

public record AdminCategoryResponse(List<Item> categories) {
    public record Item(Integer categoryId, String name, long classCount, boolean active, int sortOrder) {}
}

package com.greenproject.classway.dto;

public record MyWishResponse(Integer classId, String title, String thumbnailUrl,
                             String categoryName, String classType, String region,
                             Integer price, Integer salePrice) {
}

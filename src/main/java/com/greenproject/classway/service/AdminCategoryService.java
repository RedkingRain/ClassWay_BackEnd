package com.greenproject.classway.service;

import com.greenproject.classway.dto.AdminCategoryResponse;
import com.greenproject.classway.entity.Category;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.exceptions.ResourceConflictException;
import com.greenproject.classway.exceptions.ResourceNotFoundException;
import com.greenproject.classway.repository.CategoryRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminCategoryService {
    private final CategoryRepository categories;
    private final ClassEntityRepository classes;

    @Transactional(readOnly = true)
    public AdminCategoryResponse list() {
        List<AdminCategoryResponse.Item> items = categories.findAllAdminWithClassCount().stream()
                .map(category -> new AdminCategoryResponse.Item(category.getCategoryId(), category.getName(),
                        category.getClassCount(), Boolean.TRUE.equals(category.getActive()),
                        category.getSortOrder() == null ? category.getCategoryId() : category.getSortOrder()))
                .toList();
        return new AdminCategoryResponse(items);
    }

    @Transactional
    public void create(String name) {
        String normalized = normalizedName(name);
        rejectDuplicate(normalized, null);
        Category category = new Category();
        category.setName(normalized);
        category.setSortOrder(categories.maxSortOrder() + 1);
        categories.save(category);
    }

    @Transactional
    public void rename(Integer categoryId, String name) {
        Category category = get(categoryId);
        String normalized = normalizedName(name);
        rejectDuplicate(normalized, categoryId);
        category.setName(normalized);
    }

    @Transactional
    public void setVisibility(Integer categoryId, boolean active) {
        get(categoryId).setIsActive(active);
    }

    @Transactional
    public void delete(Integer categoryId) {
        Category category = get(categoryId);
        if (classes.countByCategory_CategoryId(categoryId) > 0) {
            throw new InvalidStateException("클래스가 사용 중인 카테고리는 삭제할 수 없습니다. 노출을 끄거나 클래스의 카테고리를 먼저 변경해 주세요.");
        }
        categories.delete(category);
    }

    private Category get(Integer id) {
        return categories.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("카테고리를 찾을 수 없습니다."));
    }

    private String normalizedName(String name) {
        String normalized = name == null ? "" : name.trim();
        if (normalized.isEmpty()) throw new InvalidStateException("카테고리명을 입력해 주세요.");
        return normalized;
    }

    private void rejectDuplicate(String name, Integer currentId) {
        categories.findByNameIgnoreCase(name).ifPresent(category -> {
            if (!category.getCategoryId().equals(currentId)) {
                throw new ResourceConflictException("이미 등록된 카테고리명입니다.");
            }
        });
    }
}

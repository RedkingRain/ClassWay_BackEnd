package com.greenproject.classway.service;

import com.greenproject.classway.entity.Category;
import com.greenproject.classway.exceptions.InvalidStateException;
import com.greenproject.classway.repository.CategoryRepository;
import com.greenproject.classway.repository.ClassEntityRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminCategoryServiceTest {
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final ClassEntityRepository classes = mock(ClassEntityRepository.class);
    private final AdminCategoryService service = new AdminCategoryService(categories, classes);

    @Test
    void categoryUsedByAnyClassCannotBeDeleted() {
        Category category = new Category();
        category.setCategoryId(7);
        when(categories.findById(7)).thenReturn(Optional.of(category));
        when(classes.countByCategory_CategoryId(7)).thenReturn(1L);

        assertThrows(InvalidStateException.class, () -> service.delete(7));
        verify(categories, never()).delete(category);
    }
}

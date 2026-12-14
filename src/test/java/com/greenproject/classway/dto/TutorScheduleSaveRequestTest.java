package com.greenproject.classway.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TutorScheduleSaveRequestTest {
    @Test
    void omittedCancelIdsDefaultsToEmptyListAndPassesValidation() throws Exception {
        String json = """
                {"create":[],"capacities":[],"deleteIds":[]}
                """;
        TutorScheduleSaveRequest request = new ObjectMapper().readValue(json, TutorScheduleSaveRequest.class);

        assertEquals(List.of(), request.cancelIds());
        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            assertTrue(validatorFactory.getValidator().validate(request).isEmpty());
        }
    }
}

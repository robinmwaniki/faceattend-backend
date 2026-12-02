package com.faceattend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.common.error.GlobalExceptionHandler;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

class ApiErrorHandlingTests {

    @Test
    void invalidRequestReturnsProblemDetail() throws Exception {
        MockMvc mockMvc =
                MockMvcBuilders.standaloneSetup(new ValidationController())
                        .setControllerAdvice(new GlobalExceptionHandler())
                        .build();

        mockMvc.perform(
                        post("/__test/validation")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"value\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Request validation failed"))
                .andExpect(jsonPath("$.errors[0].field").value("value"));
    }

    @RestController
    public static class ValidationController {

        @PostMapping("/__test/validation")
        public void validate(@Valid @RequestBody ValidationRequest request) {}
    }

    public record ValidationRequest(@NotBlank String value) {}
}

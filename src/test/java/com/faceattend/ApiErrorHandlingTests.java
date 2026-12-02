package com.faceattend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.faceattend.common.error.GlobalExceptionHandler;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = ApiErrorHandlingTests.ValidationController.class)
@Import(GlobalExceptionHandler.class)
public class ApiErrorHandlingTests {

    @Autowired private MockMvc mockMvc;

    @Test
    void invalidRequestReturnsProblemDetail() throws Exception {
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

package com.faceattend.common.error;

import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail handleValidation(MethodArgumentNotValidException exception) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST, "One or more request fields are invalid.");
        problem.setType(URI.create("https://faceattend.example/problems/validation"));
        problem.setTitle("Request validation failed");
        List<ValidationError> errors =
                exception.getBindingResult().getFieldErrors().stream()
                        .map(this::toValidationError)
                        .toList();
        problem.setProperty("errors", errors);
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail handleUnreadableBody(HttpMessageNotReadableException exception) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST, "The request body is missing or malformed.");
        problem.setType(URI.create("https://faceattend.example/problems/malformed-request"));
        problem.setTitle("Malformed request");
        return problem;
    }

    private ValidationError toValidationError(FieldError error) {
        return new ValidationError(error.getField(), "Invalid value");
    }

    public record ValidationError(String field, String message) {}
}

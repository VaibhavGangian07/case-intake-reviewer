package com.caseintake.api;

import com.caseintake.api.ReviewViews.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Predictable error bodies: an error code and a message, never a stack trace or a file system path. */
@RestControllerAdvice
public class ApiErrorHandler {

    @ExceptionHandler(ReviewData.NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ApiError notFound(ReviewData.NotFoundException e) {
        return new ApiError("not_found", e.getMessage());
    }

    @ExceptionHandler(ReviewData.UnavailableException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ApiError unavailable(ReviewData.UnavailableException e) {
        return new ApiError("unavailable", e.getMessage());
    }
}

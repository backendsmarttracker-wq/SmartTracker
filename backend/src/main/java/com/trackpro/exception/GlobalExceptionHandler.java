package com.trackpro.exception;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> methodNotAllowed(org.springframework.web.HttpRequestMethodNotSupportedException ex,HttpServletRequest req){return error(HttpStatus.METHOD_NOT_ALLOWED,"Method not allowed",req.getRequestURI(),null);}
    @ExceptionHandler({org.springframework.web.bind.MissingServletRequestParameterException.class,org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,jakarta.validation.ConstraintViolationException.class})
    public ResponseEntity<ApiError> invalidParameter(Exception ex,HttpServletRequest req){return error(HttpStatus.BAD_REQUEST,"Invalid request parameter",req.getRequestURI(),null);}

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ApiError> forbidden(org.springframework.security.access.AccessDeniedException ex,HttpServletRequest req) {
        return error(HttpStatus.FORBIDDEN,"Forbidden",req.getRequestURI(),null);
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> malformed(org.springframework.http.converter.HttpMessageNotReadableException ex,HttpServletRequest req) {
        return error(HttpStatus.BAD_REQUEST,"Invalid request body",req.getRequestURI(),null);
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<ApiError> status(org.springframework.web.server.ResponseStatusException ex,HttpServletRequest req) {
        var result=error(HttpStatus.valueOf(ex.getStatusCode().value()),ex.getReason(),req.getRequestURI(),null);
        if(ex.getStatusCode().value()==429)return ResponseEntity.status(429).header("Retry-After","60").body(result.getBody());
        return result;
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ApiError> notFound(NotFoundException ex, HttpServletRequest req) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage(), req.getRequestURI(), null);
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ApiError> badRequest(BadRequestException ex, HttpServletRequest req) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage(), req.getRequestURI(), null);
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiError> unauthorized(UnauthorizedException ex, HttpServletRequest req) {
        return error(HttpStatus.UNAUTHORIZED, ex.getMessage(), req.getRequestURI(), null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> validation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        Map<String, Object> details = new LinkedHashMap<>();
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            fields.put(fieldError.getField(), fieldError.getDefaultMessage());
        }
        details.put("fields", fields);
        // Name the offending fields so every form shows what to correct, not a bare "Validation failed".
        StringBuilder message = new StringBuilder();
        fields.forEach((field, problem) -> {
            if (message.length() > 0) message.append("; ");
            message.append(humanField(field)).append(": ").append(problem == null ? "is invalid" : problem);
        });
        ex.getBindingResult().getGlobalErrors().forEach(global -> {
            if (message.length() > 0) message.append("; ");
            message.append(global.getDefaultMessage());
        });
        return error(HttpStatus.BAD_REQUEST, message.length() == 0 ? "Validation failed" : message.toString(), req.getRequestURI(), details);
    }

    @ExceptionHandler({org.springframework.transaction.CannotCreateTransactionException.class,
            org.springframework.dao.DataAccessResourceFailureException.class})
    public ResponseEntity<ApiError> databaseUnavailable(Exception ex, HttpServletRequest req) {
        // Covers the relational database and the Redis-backed stores (sessions, rate limits, confirmation tokens).
        boolean redis=ex instanceof org.springframework.data.redis.RedisConnectionFailureException;
        log.error("{} unavailable for {}", redis?"Redis":"Database", req.getRequestURI(), ex);
        return error(HttpStatus.SERVICE_UNAVAILABLE, "A required service is temporarily unavailable. Please retry.", req.getRequestURI(), null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unknown(Exception ex, HttpServletRequest req) {
        log.error("Unhandled request failure for {}", req.getRequestURI(), ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error", req.getRequestURI(), null);
    }

    /** "vehicleLimit" → "Vehicle limit", "registrationDetails.driverName" → "Driver name". */
    static String humanField(String field) {
        String leaf = field.substring(field.lastIndexOf('.') + 1).replaceAll("\\[\\d+]", "");
        String spaced = leaf.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT);
        return spaced.isEmpty() ? field : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private ResponseEntity<ApiError> error(HttpStatus status, String message, String path, Map<String, Object> details) {
        ApiError body = new ApiError(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                message,
                path,
                details
        );
        return ResponseEntity.status(status).body(body);
    }
}

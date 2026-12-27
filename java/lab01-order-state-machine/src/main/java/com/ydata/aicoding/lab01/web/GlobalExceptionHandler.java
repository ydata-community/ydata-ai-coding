package com.ydata.aicoding.lab01.web;

import com.ydata.aicoding.lab01.exception.IllegalStateTransitionException;
import com.ydata.aicoding.lab01.exception.OrderAuditException;
import com.ydata.aicoding.lab01.exception.OrderNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(IllegalStateTransitionException.class)
    public ResponseEntity<Map<String, String>> handleIllegalTransition(IllegalStateTransitionException ex) {
        return buildError(HttpStatus.CONFLICT, "ILLEGAL_TRANSITION", ex.getMessage());
    }

    @ExceptionHandler(OrderNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(OrderNotFoundException ex) {
        return buildError(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(OrderAuditException.class)
    public ResponseEntity<Map<String, String>> handleAuditFailure(OrderAuditException ex) {
        return buildError(HttpStatus.INTERNAL_SERVER_ERROR, "AUDIT_FAILED", ex.getMessage());
    }

    private ResponseEntity<Map<String, String>> buildError(HttpStatus status, String code, String message) {
        Map<String, String> body = new LinkedHashMap<String, String>();
        body.put("error", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}

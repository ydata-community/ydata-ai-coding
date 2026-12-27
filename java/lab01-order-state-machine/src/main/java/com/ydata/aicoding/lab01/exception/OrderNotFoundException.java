package com.ydata.aicoding.lab01.exception;

public class OrderNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public OrderNotFoundException(String orderId) {
        super("Work order not found: " + orderId);
    }
}

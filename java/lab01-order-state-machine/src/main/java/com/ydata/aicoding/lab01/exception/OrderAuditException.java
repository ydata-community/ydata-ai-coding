package com.ydata.aicoding.lab01.exception;

/**
 * Checked exception simulating a downstream audit failure during order creation.
 */
public class OrderAuditException extends Exception {
    private static final long serialVersionUID = 1L;

    public OrderAuditException(String message) {
        super(message);
    }
}

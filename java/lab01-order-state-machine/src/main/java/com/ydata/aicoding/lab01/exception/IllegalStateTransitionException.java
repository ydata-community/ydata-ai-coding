package com.ydata.aicoding.lab01.exception;

import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.OrderStatus;

public class IllegalStateTransitionException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public IllegalStateTransitionException(OrderStatus fromStatus, OrderAction action) {
        super("Illegal state transition: cannot apply action " + action + " from status " + fromStatus);
    }

    public IllegalStateTransitionException(String message) {
        super(message);
    }
}

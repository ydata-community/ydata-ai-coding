package com.ydata.aicoding.lab01.domain;

public class TransitionRequest {
    private OrderAction action;

    public TransitionRequest() {
    }

    public TransitionRequest(OrderAction action) {
        this.action = action;
    }

    public OrderAction getAction() {
        return action;
    }

    public void setAction(OrderAction action) {
        this.action = action;
    }
}

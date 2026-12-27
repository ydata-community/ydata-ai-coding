package com.ydata.aicoding.lab01.domain;

import java.sql.Timestamp;

public class WorkOrder {
    private String id;
    private String idempotencyKey;
    private String title;
    private String applicant;
    private OrderStatus status;
    private Timestamp createdAt;

    public WorkOrder() {
    }

    public WorkOrder(String id, String idempotencyKey, String title, String applicant,
                     OrderStatus status, Timestamp createdAt) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
        this.title = title;
        this.applicant = applicant;
        this.status = status;
        this.createdAt = createdAt;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getApplicant() {
        return applicant;
    }

    public void setApplicant(String applicant) {
        this.applicant = applicant;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public void setStatus(OrderStatus status) {
        this.status = status;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }
}

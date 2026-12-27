package com.ydata.aicoding.lab01.domain;

public class CreateOrderRequest {
    private String title;
    private String applicant;

    public CreateOrderRequest() {
    }

    public CreateOrderRequest(String title, String applicant) {
        this.title = title;
        this.applicant = applicant;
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
}

package com.rfkj.huntingserver.dto;

public enum TaskStatus {
    PENDING("PENDING"),
    RESOLVED("RESOLVED"),
    REJECTED("REJECT");

    private String status;

    TaskStatus(String status) {
        this.status = status;
    }

    @Override
    public String toString() {
        return this.status;
    }
}

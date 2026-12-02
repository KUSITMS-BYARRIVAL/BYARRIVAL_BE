package com.byarrival.domain.metric.entity;

/**
 * 가입 후 1주(가입일 포함 7일) 안에 노선을 완주했는지
 */
public enum CompletionGroup {
    COMPLETED("완주 경험 있음"),
    NOT_COMPLETED("완주 경험 없음");

    private final String label;

    CompletionGroup(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

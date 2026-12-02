package com.byarrival.domain.metric.entity;

/**
 * 리텐션 코호트를 나누는 기준(ADM-S08-3)
 */
public enum RetentionGroupBy {
    /** 가입 주(월요일 시작). 최근 7주만 보여 준다 */
    SIGNUP_WEEK,
    /** 처음 고른 직군 */
    JOB,
    /** 가입 후 1주 안에 노선을 완주했는지 */
    COMPLETION
}

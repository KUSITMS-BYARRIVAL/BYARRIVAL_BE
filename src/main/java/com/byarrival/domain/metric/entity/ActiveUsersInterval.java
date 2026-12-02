package com.byarrival.domain.metric.entity;

/**
 * 활성 사용자 차트 단위. 31일을 넘는 기간은 주 단위로 묶는다
 */
public enum ActiveUsersInterval {
    DAY,
    /** 월요일 시작 주. date는 그 주 월요일이다 */
    WEEK
}

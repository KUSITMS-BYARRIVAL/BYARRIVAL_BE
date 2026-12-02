package com.byarrival.domain.metric.entity;

/**
 * 리텐션에서 "활동"으로 보는 기준
 */
public enum RetentionActivity {
    /** 앱 접속(앱이 보낸 이벤트가 하나라도 있음) */
    APP_OPEN,
    /** 노선 출발 1번 이상 */
    ROUTE_START
}

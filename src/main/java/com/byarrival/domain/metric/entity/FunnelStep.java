package com.byarrival.domain.metric.entity;

import java.util.Arrays;
import java.util.List;

/**
 * 퍼널 단계. 같은 종류 안에서는 선언 순서가 단계 순서다.
 */
public enum FunnelStep {
    ROUTE_CANDIDATES_VIEW(FunnelType.ROUTE, false),
    CARD_ADD(FunnelType.ROUTE, false),
    ROUTE_START(FunnelType.ROUTE, true),
    ROUTE_COMPLETE(FunnelType.ROUTE, true),
    QUIZ_ENTER(FunnelType.ROUTE, false),
    QUIZ_COMPLETE(FunnelType.ROUTE, false),

    ONBOARDING_NICKNAME(FunnelType.ONBOARDING, false),
    ONBOARDING_TRAVEL_TYPE(FunnelType.ONBOARDING, false),
    ONBOARDING_COMMUTE_START(FunnelType.ONBOARDING, false),
    ONBOARDING_COMMUTE_TIME(FunnelType.ONBOARDING, false),
    ONBOARDING_CATEGORY(FunnelType.ONBOARDING, false),
    ONBOARDING_JOB(FunnelType.ONBOARDING, false),
    ONBOARDING_REGION(FunnelType.ONBOARDING, false),
    ONBOARDING_COMPLETE(FunnelType.ONBOARDING, false);

    private final FunnelType type;
    private final boolean conditionFiltered;

    FunnelStep(FunnelType type, boolean conditionFiltered) {
        this.type = type;
        this.conditionFiltered = conditionFiltered;
    }

    public FunnelType type() {
        return type;
    }

    /**
     * @return 컨디션 필터를 적용하는 단계인지. 출발 전 단계는 컨디션이 정해지기 전이라 전체 기준이다
     */
    public boolean conditionFiltered() {
        return conditionFiltered;
    }

    public static List<FunnelStep> of(FunnelType type) {
        return Arrays.stream(values()).filter(step -> step.type == type).toList();
    }
}

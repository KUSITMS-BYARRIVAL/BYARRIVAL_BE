package com.byarrival.domain.metric.entity;

import com.byarrival.domain.route.entity.RouteCondition;

/**
 * 퍼널 컨디션 필터. ALL이 아니면 출발 이후 단계만 그 컨디션 노선으로 센다.
 */
public enum FunnelCondition {
    ALL(null),
    SUNNY(RouteCondition.SUNNY),
    NORMAL(RouteCondition.NORMAL),
    CLOUDY(RouteCondition.CLOUDY),
    RAINY(RouteCondition.RAINY);

    private final RouteCondition routeCondition;

    FunnelCondition(RouteCondition routeCondition) {
        this.routeCondition = routeCondition;
    }

    /**
     * @return 고른 컨디션. ALL이면 null
     */
    public RouteCondition routeCondition() {
        return routeCondition;
    }
}

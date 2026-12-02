package com.byarrival.domain.metric.service;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.metric.exception.MetricErrorCode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * 지표 조회 기간. from과 to는 KST 날짜이고 둘 다 포함한다.
 */
public record MetricPeriod(LocalDate from, LocalDate to) {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 92;

    /**
     * 기간을 보내지 않으면 오늘까지 최근 30일이다. 시작이 끝보다 늦거나 92일을 넘으면 거절한다.
     */
    public static MetricPeriod resolve(LocalDate from, LocalDate to, LocalDate today) {
        LocalDate end = to == null ? today : to;
        LocalDate start = from == null ? end.minusDays(DEFAULT_DAYS - 1L) : from;
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw new BusinessException(MetricErrorCode.METRIC_INVALID_PERIOD);
        }
        return new MetricPeriod(start, end);
    }

    public long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    /**
     * @return 바로 앞의 같은 길이 기간(증감 비교용)
     */
    public MetricPeriod previous() {
        return new MetricPeriod(from.minusDays(days()), from.minusDays(1));
    }
}

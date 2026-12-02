package com.byarrival.domain.metric.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.metric.exception.MetricErrorCode;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class MetricPeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    @Test
    void 기간을_보내지_않으면_오늘까지_최근_30일이다() {
        MetricPeriod period = MetricPeriod.resolve(null, null, TODAY);

        assertThat(period.from()).isEqualTo(LocalDate.of(2026, 11, 3));
        assertThat(period.to()).isEqualTo(TODAY);
        assertThat(period.days()).isEqualTo(30);
    }

    @Test
    void 최대_92일까지_조회할_수_있다() {
        LocalDate to = LocalDate.of(2026, 11, 30);

        assertThat(MetricPeriod.resolve(to.minusDays(91), to, TODAY).days()).isEqualTo(92);
        assertThatThrownBy(() -> MetricPeriod.resolve(to.minusDays(92), to, TODAY))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(MetricErrorCode.METRIC_INVALID_PERIOD);
    }

    @Test
    void 시작이_끝보다_늦으면_거절한다() {
        assertThatThrownBy(() -> MetricPeriod.resolve(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9), TODAY))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(MetricErrorCode.METRIC_INVALID_PERIOD);
    }

    @Test
    void 앞_기간은_바로_앞의_같은_길이_기간이다() {
        MetricPeriod period = new MetricPeriod(LocalDate.of(2026, 11, 26), LocalDate.of(2026, 12, 2));

        assertThat(period.previous()).isEqualTo(new MetricPeriod(LocalDate.of(2026, 11, 19), LocalDate.of(2026, 11, 25)));
    }
}

package com.byarrival.domain.metric.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.byarrival.domain.metric.config.MetricProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class MetricCacheTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T00:00:00Z"));
    private final MetricCache cache = new MetricCache(clock, new MetricProperties(
        new MetricProperties.PostHog("https://us.posthog.com", 1L, "", Duration.ofSeconds(1), Duration.ofSeconds(1)),
        Duration.ofHours(1)));

    @Test
    void 캐시_시간_안에는_다시_조회하지_않는다() {
        AtomicInteger loads = new AtomicInteger();

        cache.get("overview", loads::incrementAndGet);
        clock.advance(Duration.ofMinutes(59));
        Integer second = cache.get("overview", loads::incrementAndGet);

        assertThat(second).isEqualTo(1);
        assertThat(loads).hasValue(1);
    }

    @Test
    void 캐시_시간이_지나면_다시_조회한다() {
        AtomicInteger loads = new AtomicInteger();

        cache.get("overview", loads::incrementAndGet);
        clock.advance(Duration.ofHours(1));
        Integer second = cache.get("overview", loads::incrementAndGet);

        assertThat(second).isEqualTo(2);
    }

    @Test
    void 조회에_실패하면_담지_않고_다음_요청에서_다시_조회한다() {
        assertThatThrownBy(() -> cache.get("overview", () -> {
            throw new IllegalStateException("PostHog 실패");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(cache.get("overview", () -> "ok")).isEqualTo("ok");
    }

    @Test
    void 조건이_다르면_따로_담는다() {
        cache.get("overview:a", () -> "a");

        assertThat(cache.get("overview:b", () -> "b")).isEqualTo("b");
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Seoul");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

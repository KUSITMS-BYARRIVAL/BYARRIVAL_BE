package com.byarrival.domain.metric.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 어드민 지표 설정(ADM-S08). 지표는 앱이 PostHog로 보낸 이벤트를 조회해 만든다.
 *
 * @param posthog  PostHog 조회 설정
 * @param cacheTtl 지표 응답을 메모리에 두는 시간. 화면의 갱신 시각(updatedAt)은 이 주기로 바뀐다
 */
@ConfigurationProperties(prefix = "metric")
public record MetricProperties(PostHog posthog, Duration cacheTtl) {

    public MetricProperties {
        if (posthog == null) {
            throw new IllegalArgumentException("metric.posthog 설정이 필요합니다.");
        }
        requirePositive(cacheTtl, "metric.cache-ttl");
    }

    /**
     * @param host           PostHog 주소(리전별로 다르다. 예: https://us.posthog.com)
     * @param projectId      이벤트가 쌓이는 PostHog 프로젝트 ID
     * @param personalApiKey Query Read 권한만 준 Personal API Key. 비어 있으면 지표를 조회하지 않는다
     * @param connectTimeout 연결 제한 시간
     * @param readTimeout    응답 제한 시간
     */
    public record PostHog(
        String host,
        Long projectId,
        String personalApiKey,
        Duration connectTimeout,
        Duration readTimeout
    ) {

        public PostHog {
            if (host == null || !host.startsWith("https://")) {
                throw new IllegalArgumentException("metric.posthog.host는 https 주소여야 합니다.");
            }
            if (projectId == null || projectId <= 0) {
                throw new IllegalArgumentException("metric.posthog.project-id는 0보다 커야 합니다.");
            }
            requirePositive(connectTimeout, "metric.posthog.connect-timeout");
            requirePositive(readTimeout, "metric.posthog.read-timeout");
        }

        public boolean configured() {
            return personalApiKey != null && !personalApiKey.isBlank();
        }

        @Override
        public String toString() {
            // 키가 로그나 오류 메시지에 찍히지 않게 한다
            return "PostHog[host=" + host + ", projectId=" + projectId + ", configured=" + configured() + "]";
        }
    }

    private static void requirePositive(Duration duration, String name) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + "는 0보다 커야 합니다.");
        }
    }
}

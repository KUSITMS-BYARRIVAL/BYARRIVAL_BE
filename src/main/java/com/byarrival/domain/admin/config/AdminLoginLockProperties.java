package com.byarrival.domain.admin.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 어드민 로그인 실패 잠금 설정(ADM-01: 5회 실패 시 10분 잠금).
 *
 * @param maxFailures  이 횟수만큼 연속으로 틀리면 잠근다
 * @param lockDuration 잠그는 시간
 */
@ConfigurationProperties(prefix = "admin.login-lock")
public record AdminLoginLockProperties(
    int maxFailures,
    Duration lockDuration
) {

    public AdminLoginLockProperties {
        if (maxFailures < 1) {
            throw new IllegalArgumentException("admin.login-lock.max-failures는 1 이상이어야 합니다.");
        }
        if (lockDuration == null || !lockDuration.isPositive()) {
            throw new IllegalArgumentException("admin.login-lock.lock-duration은 0보다 커야 합니다.");
        }
    }
}

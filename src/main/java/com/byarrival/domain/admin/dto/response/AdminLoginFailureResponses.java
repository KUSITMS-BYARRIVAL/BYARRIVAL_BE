package com.byarrival.domain.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 어드민 로그인 실패 응답의 data. 화면의 실패 횟수(n/5)와 잠금 안내에 쓴다.
 */
public final class AdminLoginFailureResponses {

    private AdminLoginFailureResponses() {
    }

    /**
     * 비밀번호가 틀렸을 때(ADMIN_LOGIN_FAILED). 없는 이메일이면 data 없이 응답한다.
     *
     * @param failedCount       연속으로 틀린 횟수
     * @param maxFailures       잠기기까지 허용하는 횟수
     * @param remainingAttempts 잠기기 전에 남은 시도 횟수
     */
    @Schema(name = "AdminLoginFailure")
    public record Failure(int failedCount, int maxFailures, int remainingAttempts) {
    }

    /**
     * 잠겨 있을 때(ADMIN_LOGIN_LOCKED). 잠긴 동안에는 맞는 비밀번호도 막는다.
     *
     * @param lockedUntil      잠금이 풀리는 시각(KST)
     * @param remainingSeconds 잠금이 풀리기까지 남은 초
     */
    @Schema(name = "AdminLoginLocked")
    public record Locked(LocalDateTime lockedUntil, long remainingSeconds) {
    }
}

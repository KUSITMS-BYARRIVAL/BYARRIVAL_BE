package com.byarrival.domain.admin.service;

import com.byarrival.domain.admin.config.AdminLoginLockProperties;
import com.byarrival.domain.admin.entity.AdminAccount;
import com.byarrival.domain.admin.repository.AdminAccountRepository;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 어드민 로그인 실패 횟수와 잠금을 기록한다. 비밀번호 확인(BCrypt)은 이 트랜잭션 밖에서 하고,
 * 결과만 계정 행을 잠근 짧은 트랜잭션으로 반영해 동시에 들어온 실패도 정확히 센다.
 */
@Service
@RequiredArgsConstructor
public class AdminLoginAttemptService {

    private final AdminAccountRepository repository;
    private final AdminLoginLockProperties properties;

    /**
     * @return 반영한 뒤의 실패 횟수와 잠금 해제 시각
     */
    @Transactional
    public AttemptState recordFailure(Long adminId, LocalDateTime now) {
        AdminAccount account = repository.findForUpdate(adminId).orElseThrow();
        // 다른 요청이 먼저 잠갔으면 더 세지 않는다
        if (!account.isLockedAt(now)) {
            account.recordLoginFailure(now, properties.maxFailures(), properties.lockDuration());
        }
        return new AttemptState(account.getFailedLoginCount(), account.getLockedUntil());
    }

    @Transactional
    public void recordSuccess(Long adminId) {
        repository.findForUpdate(adminId).ifPresent(AdminAccount::recordLoginSuccess);
    }

    public record AttemptState(int failedCount, LocalDateTime lockedUntil) {

        public boolean isLockedAt(LocalDateTime now) {
            return lockedUntil != null && now.isBefore(lockedUntil);
        }
    }
}

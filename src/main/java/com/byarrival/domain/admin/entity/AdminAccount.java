package com.byarrival.domain.admin.entity;

import com.byarrival.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 운영진 계정(ADM-01). 앱 회원과 분리하며, 가입 화면 없이 SQL로 등록한다.
 */
@Entity
@Table(name = "admin_account")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAccount extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 254)
    private String email;

    /** 어드민 화면에 보여 줄 운영자 이름 */
    @Column(nullable = false, length = 30)
    private String name;

    @Column(nullable = false, length = 100)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AdminRole role;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private int tokenVersion;

    /** 비밀번호를 연속으로 틀린 횟수 */
    @Column(nullable = false)
    private int failedLoginCount;

    /** 이 시각 전까지 로그인을 막는다. 잠기지 않았으면 null */
    private LocalDateTime lockedUntil;

    public boolean isLockedAt(LocalDateTime now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    /**
     * 비밀번호 실패를 센다. 잠금이 풀린 뒤의 첫 실패는 1부터 다시 센다. 정해진 횟수에 닿으면 잠근다.
     */
    public void recordLoginFailure(LocalDateTime now, int maxFailures, Duration lockDuration) {
        if (lockedUntil != null && !now.isBefore(lockedUntil)) {
            failedLoginCount = 0;
            lockedUntil = null;
        }
        failedLoginCount++;
        if (failedLoginCount >= maxFailures) {
            lockedUntil = now.plus(lockDuration);
        }
    }

    /**
     * 로그인에 성공하면 실패 횟수와 잠금을 지운다.
     */
    public void recordLoginSuccess() {
        failedLoginCount = 0;
        lockedUntil = null;
    }
}

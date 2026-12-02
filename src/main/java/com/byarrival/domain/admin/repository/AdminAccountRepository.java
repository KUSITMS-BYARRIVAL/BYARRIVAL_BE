package com.byarrival.domain.admin.repository;

import com.byarrival.domain.admin.entity.AdminAccount;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AdminAccountRepository extends JpaRepository<AdminAccount, Long> {

    Optional<AdminAccount> findByEmail(String email);

    Optional<AdminAccount> findByIdAndActiveTrue(Long id);

    // 동시에 들어온 로그인 실패가 횟수를 덮어쓰지 않게 계정 행을 잠그고 센다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM AdminAccount a WHERE a.id = :id")
    Optional<AdminAccount> findForUpdate(@Param("id") Long id);

    @Transactional
    @Modifying(clearAutomatically = true)
    @Query(value = "UPDATE admin_account SET token_version = token_version + 1, updated_at = :now WHERE id = :id",
        nativeQuery = true)
    int increaseTokenVersion(@Param("id") Long id, @Param("now") LocalDateTime now);
}

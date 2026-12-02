package com.byarrival.domain.user.service;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.common.exception.CommonErrorCode;
import com.byarrival.common.storage.FileDeletionService;
import com.byarrival.domain.region.dto.response.RegionResponse;
import com.byarrival.domain.region.service.RegionService;
import com.byarrival.domain.term.service.TermService;
import com.byarrival.domain.user.dto.response.NotificationPermissionResponse;
import com.byarrival.domain.user.dto.response.UserMeResponse;
import com.byarrival.domain.user.dto.response.UserRestrictionResponse;
import com.byarrival.domain.user.entity.JobGroup;
import com.byarrival.domain.user.entity.NotificationPermission;
import com.byarrival.domain.user.entity.SocialProvider;
import com.byarrival.domain.user.entity.User;
import com.byarrival.domain.user.entity.UserInterestCategory;
import com.byarrival.domain.user.entity.UserJobGroup;
import com.byarrival.domain.user.entity.UserRegionHistory;
import com.byarrival.domain.user.entity.UserStatus;
import com.byarrival.domain.user.repository.UserInterestCategoryRepository;
import com.byarrival.domain.user.repository.UserJobGroupRepository;
import com.byarrival.domain.user.repository.UserJobGroupRepository.FirstJobGroup;
import com.byarrival.domain.user.repository.UserRegionHistoryRepository;
import com.byarrival.domain.user.repository.UserRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 조회·가입
 */
@Service
@RequiredArgsConstructor
public class UserService {

    /** 탈퇴 회원 데이터 보관 기간. 이 기간 안에 재가입하면 복원하고, 지나면 파기한다. */
    public static final Period WITHDRAWN_RETENTION = Period.ofMonths(6);

    private final UserRepository userRepository;
    private final UserInterestCategoryRepository userInterestCategoryRepository;
    private final UserJobGroupRepository userJobGroupRepository;
    private final UserRegionHistoryRepository userRegionHistoryRepository;
    private final RegionService regionService;
    private final TermService termService;
    private final FileDeletionService fileDeletionService;
    private final UserRestrictionService userRestrictionService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Optional<User> findActiveUser(SocialProvider provider, String providerUserId) {
        return userRepository.findByProviderAndProviderUserIdAndStatus(provider, providerUserId, UserStatus.ACTIVE);
    }

    @Transactional(readOnly = true)
    public boolean isActiveUser(Long userId) {
        return userRepository.existsByIdAndStatus(userId, UserStatus.ACTIVE);
    }

    /**
     * 탈퇴했거나 없는 회원이면 UNAUTHORIZED로 응답해 앱이 로그인 화면으로 이동하게 한다.
     */
    @Transactional(readOnly = true)
    public UserMeResponse getMe(Long userId) {
        User user = getActiveUser(userId);
        UserRestrictionResponse restriction = userRestrictionService.findActive(userId)
            .map(UserRestrictionResponse::from)
            .orElse(null);
        return UserMeResponse.of(user, termService.hasAgreedRequiredTerms(userId), findInterestCategoryIds(userId),
            findJobGroups(userId), findRegion(user), restriction);
    }

    @Transactional
    public NotificationPermissionResponse updateNotificationPermission(Long userId, NotificationPermission permission) {
        User user = getActiveUser(userId);
        user.updateNotificationPermission(permission);
        return NotificationPermissionResponse.from(user.getNotificationPermission());
    }

    /**
     * OS 알림 권한을 아직 묻지 않았으면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Optional<NotificationPermission> findNotificationPermission(Long userId) {
        return userRepository.findById(userId).map(User::getNotificationPermission);
    }

    /**
     * 보관 기간 안에 탈퇴한 같은 소셜 계정이 있으면 다시 활성화한다. 보관한 프로필·설정·이용 이력을 그대로 쓴다.
     * 같은 소셜 계정의 활성 회원이 이미 있으면 유니크 인덱스 위반(DataIntegrityViolationException)이 발생한다.
     */
    @Transactional
    public Optional<User> restoreWithdrawnUser(SocialProvider provider, String providerUserId) {
        LocalDateTime since = LocalDateTime.now(clock).minus(WITHDRAWN_RETENTION);
        return userRepository
            .findFirstByProviderAndProviderUserIdAndStatusAndWithdrawnAtGreaterThanEqualOrderByWithdrawnAtDesc(
                provider, providerUserId, UserStatus.WITHDRAWN, since)
            .map(user -> {
                user.restore();
                return userRepository.saveAndFlush(user);
            });
    }

    /**
     * 탈퇴 상태로 바꾼다. 데이터는 보관 기간 동안 남겨 둔다.
     * 같은 회원의 설정 변경과 겹치면 users 행을 통째로 덮어쓰므로, 설정 변경처럼 행을 잠그고 바꾼다.
     *
     * @return 탈퇴한 회원. 소셜 연결 끊기에 provider와 providerUserId를 쓴다.
     */
    @Transactional
    public User withdraw(Long userId) {
        User user = getActiveUserForUpdate(userId);
        user.withdraw(LocalDateTime.now(clock));
        return user;
    }

    /**
     * 암호화한 Apple refresh token을 저장한다. 새로 로그인할 때마다 최신 토큰으로 바꾼다.
     */
    @Transactional
    public void saveAppleRefreshToken(Long userId, String encryptedRefreshToken) {
        getActiveUserForUpdate(userId).updateAppleRefreshToken(encryptedRefreshToken);
    }

    /**
     * 보관 기간이 지난 탈퇴 회원과 그 회원의 데이터를 지운다.
     * 프로필 이미지 파일은 같은 트랜잭션에서 삭제 작업으로 남기고, 파일 삭제 작업자가 지운다.
     *
     * @return 파기한 회원 수
     */
    @Transactional
    public int deleteExpiredWithdrawnUsers() {
        LocalDateTime before = LocalDateTime.now(clock).minus(WITHDRAWN_RETENTION);
        List<String> profileImageUrls = userRepository.findAllForPurge(UserStatus.WITHDRAWN, before).stream()
            .map(User::getProfileImageUrl)
            .filter(Objects::nonNull)
            .toList();
        fileDeletionService.enqueue(profileImageUrls);
        return userRepository.deleteByStatusAndWithdrawnAtBefore(UserStatus.WITHDRAWN, before);
    }

    /**
     * 같은 소셜 계정의 활성 회원이 이미 있으면 유니크 인덱스 위반(DataIntegrityViolationException)이 발생한다.
     */
    @Transactional
    public User signUp(SocialProvider provider, String providerUserId) {
        return userRepository.saveAndFlush(User.signUp(provider, providerUserId));
    }

    /**
     * 회원별로 처음 고른 직군. 직군을 고르지 않은 회원은 결과에 없다.
     */
    @Transactional(readOnly = true)
    public Map<Long, JobGroup> findFirstJobGroups(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, JobGroup> jobGroups = new HashMap<>();
        for (FirstJobGroup row : userJobGroupRepository.findFirstJobGroups(userIds)) {
            jobGroups.put(row.getUserId(), row.getJobGroup());
        }
        return jobGroups;
    }

    @Transactional(readOnly = true)
    public List<Long> findInterestCategoryIds(Long userId) {
        return userInterestCategoryRepository.findCategoryIdsByUserId(userId);
    }

    /**
     * 관심 분야를 통째로 바꾼다. 카테고리 존재 여부는 호출하는 쪽에서 확인한다.
     */
    @Transactional
    public void replaceInterestCategories(Long userId, Collection<Long> categoryIds) {
        userInterestCategoryRepository.deleteAllByUserIdInBatch(userId);
        userInterestCategoryRepository.saveAll(categoryIds.stream()
            .distinct()
            .map(categoryId -> UserInterestCategory.of(userId, categoryId))
            .toList());
    }

    /**
     * 활동 중인 회원. 탈퇴했거나 없는 회원이면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Optional<User> findActiveById(Long userId) {
        return userRepository.findByIdAndStatus(userId, UserStatus.ACTIVE);
    }

    /**
     * 활동 중인 회원 행을 잠그고 가져온다. 호출하는 쪽의 트랜잭션 안에서 부른다. 탈퇴했거나 없는 회원이면 비어 있다.
     */
    public Optional<User> findActiveByIdForUpdate(Long userId) {
        return userRepository.findForUpdate(userId, UserStatus.ACTIVE);
    }

    /**
     * 고른 순서대로 돌려준다.
     */
    @Transactional(readOnly = true)
    public List<JobGroup> findJobGroups(Long userId) {
        return userJobGroupRepository.findJobGroupsByUserId(userId);
    }

    /**
     * 근무 지역을 고르지 않았으면 null이다.
     */
    @Transactional(readOnly = true)
    public RegionResponse findRegion(User user) {
        return regionService.findRegion(user.getRegionSigunguId()).orElse(null);
    }

    /**
     * 근무 지역을 바꾸고, 실제로 바뀌었으면 변경 이력을 남긴다(MY-12). 지역 존재 여부는 호출하는 쪽에서 확인한다.
     * 엔티티를 바꾸므로 호출하는 쪽의 트랜잭션 안에서 부른다. 트랜잭션 없이 부르면 지역은 저장되지 않고 이력만 남으므로 예외를 낸다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changeRegion(User user, Integer sigunguId) {
        if (user.changeRegion(sigunguId)) {
            userRegionHistoryRepository.save(UserRegionHistory.of(user.getId(), sigunguId));
        }
    }

    /**
     * 직군을 통째로 바꾸고 목록 순서를 고른 순서로 저장한다. 개수·중복 검증은 호출하는 쪽에서 한다.
     */
    @Transactional
    public void replaceJobGroups(Long userId, List<JobGroup> jobGroups) {
        userJobGroupRepository.deleteAllByUserIdInBatch(userId);
        List<UserJobGroup> rows = new ArrayList<>();
        for (int i = 0; i < jobGroups.size(); i++) {
            rows.add(UserJobGroup.of(userId, jobGroups.get(i), i + 1));
        }
        userJobGroupRepository.saveAll(rows);
    }

    /**
     * 설정을 바꾸기 전에 회원 행을 잠그고 가져온다. 같은 회원의 변경 요청은 앞 트랜잭션이 끝날 때까지 기다린다.
     * 호출하는 쪽의 트랜잭션 안에서 부른다. 탈퇴했거나 없는 회원이면 UNAUTHORIZED로 응답한다.
     */
    public User getActiveUserForUpdate(Long userId) {
        return userRepository.findForUpdate(userId, UserStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
    }

    /**
     * 탈퇴했거나 없는 회원이면 UNAUTHORIZED로 응답해 앱이 로그인 화면으로 이동하게 한다.
     * 엔티티를 바꾸려면 호출하는 쪽의 트랜잭션 안에서 부른다.
     */
    public User getActiveUser(Long userId) {
        return userRepository.findByIdAndStatus(userId, UserStatus.ACTIVE)
            .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
    }
}

package com.byarrival.domain.metric.dto.response;

import com.byarrival.domain.metric.entity.ActiveUsersInterval;
import com.byarrival.domain.metric.entity.FunnelCondition;
import com.byarrival.domain.metric.entity.FunnelStep;
import com.byarrival.domain.metric.entity.FunnelType;
import com.byarrival.domain.metric.entity.RetentionActivity;
import com.byarrival.domain.metric.entity.RetentionGroupBy;
import com.byarrival.domain.route.entity.RouteCondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 어드민 지표 API 응답 모음(ADM-S08 ~ S08-4). 인원은 모두 고유 사용자 수이고, 비율은 분자·분모로 준다.
 * updatedAt은 PostHog에서 데이터를 가져온 시각(KST)이다.
 */
public final class AdminMetricResponses {

    private AdminMetricResponses() {
    }

    /**
     * 개요 탭(ADM-S08)
     *
     * @param conditions 기간 안 마지막으로 고른 컨디션별 사람 수. 네 컨디션을 모두 준다
     */
    @Schema(name = "AdminMetricOverview")
    public record Overview(LocalDateTime updatedAt, LocalDate from, LocalDate to, Kpis kpis,
                           ActiveUsers dailyActiveUsers, List<ConditionUsers> conditions) {
    }

    /**
     * @param newSignups        신규 가입(login_complete 중 is_new_user=true)
     * @param weeklyActiveUsers 기간 마지막 날(to) 포함 최근 7일 동안 이벤트를 보낸 사람 수
     * @param onboarding        온보딩 완료 수 / 닉네임 화면 진입 수
     * @param routeCompletion   노선 완주 수 / 노선 출발 수(노선 단위)
     */
    @Schema(name = "AdminMetricKpis")
    public record Kpis(CountKpi newSignups, CountKpi weeklyActiveUsers, Onboarding onboarding,
                       RouteCompletion routeCompletion) {
    }

    /**
     * @param previous 바로 앞 같은 길이 기간의 값. 그 기간 데이터가 다 모이지 않았으면 null
     */
    @Schema(name = "AdminMetricCountKpi")
    public record CountKpi(long value, Long previous) {
    }

    @Schema(name = "AdminMetricOnboarding")
    public record Onboarding(long completed, long entered, Long previousCompleted, Long previousEntered) {
    }

    @Schema(name = "AdminMetricRouteCompletion")
    public record RouteCompletion(long completed, long started, Long previousCompleted, Long previousStarted) {
    }

    /**
     * @param interval 31일까지는 DAY, 넘으면 WEEK(월요일 시작, 주간 고유 사용자)
     * @param points   기간 안 모든 날짜(또는 주)를 빠짐없이 준다. 활동이 없으면 0
     */
    @Schema(name = "AdminMetricActiveUsers")
    public record ActiveUsers(ActiveUsersInterval interval, List<ActiveUsersPoint> points) {
    }

    /**
     * @param date WEEK이면 그 주 월요일
     */
    @Schema(name = "AdminMetricActiveUsersPoint")
    public record ActiveUsersPoint(LocalDate date, long users) {
    }

    @Schema(name = "AdminMetricConditionUsers")
    public record ConditionUsers(RouteCondition condition, long users) {
    }

    /**
     * 퍼널 탭(ADM-S08-2). 기간 안에 첫 단계에 들어온 사람이 이후 단계에 순서대로 도달했는지 센다.
     *
     * @param conditionCompletion 컨디션별 노선 출발·완주 수(노선 단위). ONBOARDING이면 빈 목록
     */
    @Schema(name = "AdminMetricFunnel")
    public record Funnel(LocalDateTime updatedAt, LocalDate from, LocalDate to, FunnelType type,
                         FunnelCondition condition, List<FunnelStepUsers> steps,
                         List<ConditionCompletion> conditionCompletion) {
    }

    @Schema(name = "AdminMetricFunnelStep")
    public record FunnelStepUsers(FunnelStep step, long users) {
    }

    @Schema(name = "AdminMetricConditionCompletion")
    public record ConditionCompletion(RouteCondition condition, long started, long completed) {
    }

    /**
     * 리텐션 탭(ADM-S08-3). 기간은 가입 기간이다.
     *
     * @param completionComparison 가입 후 1주 안에 완주했는지에 따른 1주 차 리텐션
     */
    @Schema(name = "AdminMetricRetention")
    public record Retention(LocalDateTime updatedAt, LocalDate from, LocalDate to, RetentionGroupBy groupBy,
                            RetentionActivity activity, List<RetentionRow> rows,
                            CompletionComparison completionComparison) {
    }

    /**
     * @param key   SIGNUP_WEEK면 가입 주 월요일(yyyy-MM-dd), JOB이면 직군 코드(고르지 않았으면 NONE), COMPLETION이면 완주 구분
     * @param label 화면 표시 이름. 예: 10.05 주, IT개발·데이터, 완주 경험 있음
     * @param size  가입 인원
     * @param weeks 가입 후 1~4주 차 칸
     */
    @Schema(name = "AdminMetricRetentionRow")
    public record RetentionRow(String key, String label, long size, List<RetentionCell> weeks) {
    }

    /**
     * k주 차는 가입일로부터 7k일째부터 7일이다.
     *
     * @param week     몇 주 차인지(1~4)
     * @param eligible 그 주가 끝난 사람 수(비율의 분모). 아직 주가 끝나지 않은 사람은 빼고 센다
     * @param active   eligible 중 그 주에 활동한 사람 수. eligible이 0이면 null
     */
    @Schema(name = "AdminMetricRetentionCell")
    public record RetentionCell(int week, long eligible, Long active) {
    }

    @Schema(name = "AdminMetricCompletionComparison")
    public record CompletionComparison(CompletionRetention completed, CompletionRetention notCompleted) {
    }

    /**
     * @param size          1주 차가 끝난 가입자 수
     * @param retainedWeek1 그중 1주 차에 활동한 사람 수
     */
    @Schema(name = "AdminMetricCompletionRetention")
    public record CompletionRetention(long size, long retainedWeek1) {
    }

    /**
     * 알림·콘텐츠 탭(ADM-S08-4). 클릭·저장 수는 사람 수가 아니라 이벤트 수다.
     *
     * @param pushClicks       푸시 유형별 클릭 수. 알려진 7개 유형은 0이어도 주고, 그 밖의 유형이 들어오면 뒤에 붙인다
     * @param pushPermission   요청 위치별 알림 권한 결과. 온보딩은 기록이 없어도 준다
     * @param categoryCardAdds 카테고리별 카드 담기 수 − 빼기 수. 서비스 카테고리를 화면 순서대로 모두 준다
     */
    @Schema(name = "AdminMetricEngagement")
    public record Engagement(LocalDateTime updatedAt, LocalDate from, LocalDate to, List<PushClick> pushClicks,
                             long notificationItemClicks, List<PushPermission> pushPermission,
                             List<CategoryCardAdd> categoryCardAdds, ContentReactions contentReactions) {
    }

    @Schema(name = "AdminMetricPushClick")
    public record PushClick(String pushType, long clicks) {
    }

    /**
     * @param source 요청 위치. 앱이 보낸 값을 대문자로 바꾼 것이다. 예: ONBOARDING
     */
    @Schema(name = "AdminMetricPushPermission")
    public record PushPermission(String source, long allow, long deny, long skip) {
    }

    @Schema(name = "AdminMetricCategoryCardAdd")
    public record CategoryCardAdd(Long categoryId, String name, long adds) {
    }

    /**
     * @param errorCodes 오류 코드별 노출 수 상위 5개
     */
    @Schema(name = "AdminMetricContentReactions")
    public record ContentReactions(long articleSave, long smalltalkSave, SmalltalkCardClick smalltalkCardClick,
                                   ShareClick shareClick, long errorView, List<ErrorCodeCount> errorCodes) {
    }

    @Schema(name = "AdminMetricSmalltalkCardClick")
    public record SmalltalkCardClick(long home, long list) {
    }

    @Schema(name = "AdminMetricShareClick")
    public record ShareClick(long linkCopy, long arrivalCard) {
    }

    @Schema(name = "AdminMetricErrorCodeCount")
    public record ErrorCodeCount(String code, long count) {
    }
}

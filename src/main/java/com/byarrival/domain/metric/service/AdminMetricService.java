package com.byarrival.domain.metric.service;

import static com.byarrival.domain.metric.service.HogQl.ACTIVE;
import static com.byarrival.domain.metric.service.HogQl.KST_DATE;
import static com.byarrival.domain.metric.service.HogQl.MAX_ROWS;
import static com.byarrival.domain.metric.service.HogQl.PERSON;
import static com.byarrival.domain.metric.service.HogQl.asDate;
import static com.byarrival.domain.metric.service.HogQl.asDates;
import static com.byarrival.domain.metric.service.HogQl.asLong;
import static com.byarrival.domain.metric.service.HogQl.asNullableLong;
import static com.byarrival.domain.metric.service.HogQl.asString;
import static com.byarrival.domain.metric.service.HogQl.date;
import static com.byarrival.domain.metric.service.HogQl.quoted;
import static com.byarrival.domain.metric.service.HogQl.range;
import static com.byarrival.domain.metric.service.HogQl.screen;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.category.service.CategoryMappingService;
import com.byarrival.domain.metric.client.PostHogQueryClient;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ActiveUsers;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ActiveUsersPoint;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.CategoryCardAdd;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ConditionCompletion;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ConditionUsers;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ContentReactions;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.CountKpi;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Engagement;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ErrorCodeCount;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Funnel;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.FunnelStepUsers;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Kpis;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Onboarding;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Overview;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.PushClick;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.PushPermission;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Retention;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.RouteCompletion;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ShareClick;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.SmalltalkCardClick;
import com.byarrival.domain.metric.entity.ActiveUsersInterval;
import com.byarrival.domain.metric.entity.FunnelCondition;
import com.byarrival.domain.metric.entity.FunnelStep;
import com.byarrival.domain.metric.entity.FunnelType;
import com.byarrival.domain.metric.entity.RetentionActivity;
import com.byarrival.domain.metric.entity.RetentionGroupBy;
import com.byarrival.domain.metric.exception.MetricErrorCode;
import com.byarrival.domain.metric.service.RetentionCalculator.SignupUser;
import com.byarrival.domain.route.entity.RouteCondition;
import com.byarrival.domain.user.entity.JobGroup;
import com.byarrival.domain.user.service.UserService;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 어드민 지표(ADM-S08 ~ S08-4). 앱이 PostHog로 보낸 이벤트를 HogQL로 조회하고, 같은 조건은 일정 시간 캐시한다.
 * 날짜는 모두 KST 달력 날짜(자정 기준)다.
 */
@Service
@RequiredArgsConstructor
public class AdminMetricService {

    /** 일별 차트를 주 단위로 바꾸는 기준. 이보다 긴 기간은 주간 고유 사용자로 묶는다 */
    static final int MAX_DAILY_POINTS = 31;
    static final int WAU_DAYS = 7;
    static final int TOP_ERROR_CODES = 5;

    /** 화면에 늘 보여 주는 푸시 유형(ADM-S08-4) */
    static final List<String> PUSH_TYPES = List.of("ROUTE_READY", "ROUTE_INCOMPLETE", "STREAK_BREAK",
        "STREAK_MILESTONE", "SMALLTALK", "POPULAR_ARTICLE", "SERVICE_NOTICE");
    static final String ONBOARDING_SOURCE = "ONBOARDING";

    private static final Map<FunnelStep, String> ONBOARDING_SCREENS = Map.of(
        FunnelStep.ONBOARDING_NICKNAME, "onboarding_nickname",
        FunnelStep.ONBOARDING_TRAVEL_TYPE, "onboarding_situation",
        FunnelStep.ONBOARDING_COMMUTE_START, "onboarding_commute_start",
        FunnelStep.ONBOARDING_COMMUTE_TIME, "onboarding_commute_time",
        FunnelStep.ONBOARDING_CATEGORY, "onboarding_category",
        FunnelStep.ONBOARDING_JOB, "onboarding_job",
        FunnelStep.ONBOARDING_REGION, "onboarding_region");

    private final PostHogQueryClient postHog;
    private final MetricCache cache;
    private final CategoryMappingService categoryMappingService;
    private final UserService userService;
    private final Clock clock;

    public Overview overview(LocalDate from, LocalDate to) {
        MetricPeriod period = MetricPeriod.resolve(from, to, today());
        return cache.get("overview:" + period, () -> loadOverview(period));
    }

    public Funnel funnel(FunnelType type, FunnelCondition condition, LocalDate from, LocalDate to) {
        MetricPeriod period = MetricPeriod.resolve(from, to, today());
        // 온보딩 퍼널에는 컨디션이 없다
        FunnelCondition applied = type == FunnelType.ROUTE ? condition : FunnelCondition.ALL;
        return cache.get("funnel:" + type + ":" + applied + ":" + period, () -> loadFunnel(type, applied, period));
    }

    public Retention retention(RetentionGroupBy groupBy, RetentionActivity activity, LocalDate from, LocalDate to) {
        MetricPeriod period = MetricPeriod.resolve(from, to, today());
        return cache.get("retention:" + groupBy + ":" + activity + ":" + period,
            () -> loadRetention(groupBy, activity, period));
    }

    public Engagement engagement(LocalDate from, LocalDate to) {
        MetricPeriod period = MetricPeriod.resolve(from, to, today());
        return cache.get("engagement:" + period, () -> loadEngagement(period));
    }

    private Overview loadOverview(MetricPeriod period) {
        KpiCounts current = kpiCounts(period);
        MetricPeriod previousPeriod = period.previous();
        KpiCounts previous = kpiCounts(previousPeriod);
        // 앞 기간 첫날부터 데이터가 있어야 비교한다. 수집을 시작하기 전 기간과 비교하면 증가처럼 보이기 때문이다
        boolean comparable = previous.firstDate() != null && !previous.firstDate().isAfter(previousPeriod.from());
        Kpis kpis = new Kpis(
            new CountKpi(current.signups(), comparable ? previous.signups() : null),
            new CountKpi(current.weeklyActive(), comparable ? previous.weeklyActive() : null),
            new Onboarding(current.onboarded(), current.nicknameEntered(),
                comparable ? previous.onboarded() : null, comparable ? previous.nicknameEntered() : null),
            new RouteCompletion(current.routesCompleted(), current.routesStarted(),
                comparable ? previous.routesCompleted() : null, comparable ? previous.routesStarted() : null));
        return new Overview(now(), period.from(), period.to(), kpis, activeUsers(period), conditions(period));
    }

    private KpiCounts kpiCounts(MetricPeriod period) {
        LocalDate wauFrom = period.to().minusDays(WAU_DAYS - 1L);
        LocalDate scanFrom = wauFrom.isBefore(period.from()) ? wauFrom : period.from();
        String inPeriod = KST_DATE + " >= " + date(period.from());
        List<Object> row = singleRow("SELECT "
            + distinctIf("event = 'login_complete' AND toString(properties.is_new_user) = 'true' AND " + inPeriod,
            PERSON) + ", "
            + distinctIf(ACTIVE + " AND " + KST_DATE + " >= " + date(wauFrom), PERSON) + ", "
            + distinctIf("event = 'onboarding_complete' AND " + inPeriod, PERSON) + ", "
            + distinctIf(screen("onboarding_nickname") + " AND " + inPeriod, PERSON) + ", "
            + distinctIf("event = 'route_complete' AND " + inPeriod, "toString(properties.route_id)") + ", "
            + distinctIf("event = 'route_start' AND " + inPeriod, "toString(properties.route_id)") + ", "
            + "min(" + KST_DATE + "), count() "
            + "FROM events WHERE " + range(scanFrom, period.to()));
        // 이벤트가 하나도 없으면 PostHog는 min 날짜를 null이 아니라 1970-01-01로 준다
        LocalDate firstDate = asLong(row.get(7)) == 0 ? null : asDate(row.get(6));
        return new KpiCounts(asLong(row.get(0)), asLong(row.get(1)), asLong(row.get(2)), asLong(row.get(3)),
            asLong(row.get(4)), asLong(row.get(5)), firstDate);
    }

    private ActiveUsers activeUsers(MetricPeriod period) {
        boolean weekly = period.days() > MAX_DAILY_POINTS;
        String bucket = weekly ? "toStartOfWeek(" + KST_DATE + ", 1)" : KST_DATE;
        Map<LocalDate, Long> users = new HashMap<>();
        for (List<Object> row : postHog.query("SELECT " + bucket + " AS bucket, count(DISTINCT person_id) "
            + "FROM events WHERE " + range(period.from(), period.to()) + " AND " + ACTIVE
            + " GROUP BY bucket ORDER BY bucket LIMIT " + MAX_ROWS)) {
            users.put(asDate(row.get(0)), asLong(row.get(1)));
        }
        List<ActiveUsersPoint> points = new ArrayList<>();
        LocalDate start = weekly ? mondayOf(period.from()) : period.from();
        for (LocalDate date = start; !date.isAfter(period.to()); date = date.plusDays(weekly ? 7 : 1)) {
            points.add(new ActiveUsersPoint(date, users.getOrDefault(date, 0L)));
        }
        return new ActiveUsers(weekly ? ActiveUsersInterval.WEEK : ActiveUsersInterval.DAY, points);
    }

    private List<ConditionUsers> conditions(MetricPeriod period) {
        Map<RouteCondition, Long> users = new EnumMap<>(RouteCondition.class);
        for (List<Object> row : postHog.query("SELECT condition, count() FROM (SELECT person_id, "
            + "argMax(toString(properties.condition), timestamp) AS condition FROM events "
            + "WHERE event = 'condition_select' AND " + range(period.from(), period.to())
            + " GROUP BY person_id) GROUP BY condition LIMIT " + MAX_ROWS)) {
            RouteCondition condition = routeCondition(asString(row.get(0)));
            if (condition != null) {
                users.put(condition, asLong(row.get(1)));
            }
        }
        return Arrays.stream(RouteCondition.values())
            .map(condition -> new ConditionUsers(condition, users.getOrDefault(condition, 0L)))
            .toList();
    }

    private Funnel loadFunnel(FunnelType type, FunnelCondition condition, MetricPeriod period) {
        List<FunnelStep> steps = FunnelStep.of(type);
        String conditions = String.join(", ", steps.stream().map(step -> stepCondition(step, condition)).toList());
        long window = period.days() * 24 * 60 * 60;
        Map<Integer, Long> personsByLevel = new HashMap<>();
        for (List<Object> row : postHog.query("SELECT level, count() FROM (SELECT person_id, "
            + "windowFunnel(" + window + ")(toDateTime(timestamp), " + conditions + ") AS level FROM events "
            + "WHERE " + range(period.from(), period.to()) + " AND event IN (" + quoted(funnelEvents(type)) + ") "
            + "GROUP BY person_id) WHERE level > 0 GROUP BY level LIMIT " + MAX_ROWS)) {
            personsByLevel.put((int) asLong(row.get(0)), asLong(row.get(1)));
        }
        // level은 순서대로 도달한 마지막 단계다. k단계 인원은 level이 k 이상인 사람 수다
        List<FunnelStepUsers> stepUsers = new ArrayList<>();
        for (int index = 0; index < steps.size(); index++) {
            int level = index + 1;
            long users = personsByLevel.entrySet().stream()
                .filter(entry -> entry.getKey() >= level)
                .mapToLong(Map.Entry::getValue)
                .sum();
            stepUsers.add(new FunnelStepUsers(steps.get(index), users));
        }
        List<ConditionCompletion> conditionCompletion = type == FunnelType.ROUTE
            ? conditionCompletion(period) : List.of();
        return new Funnel(now(), period.from(), period.to(), type, condition, stepUsers, conditionCompletion);
    }

    private static String stepCondition(FunnelStep step, FunnelCondition condition) {
        String base = switch (step) {
            case ROUTE_CANDIDATES_VIEW -> "event = 'route_candidates_view'";
            case CARD_ADD -> "event = 'card_add'";
            case ROUTE_START -> "event = 'route_start'";
            case ROUTE_COMPLETE -> "event = 'route_complete'";
            case QUIZ_ENTER -> screen("quiz");
            case QUIZ_COMPLETE -> "event = 'quiz_complete'";
            case ONBOARDING_COMPLETE -> "event = 'onboarding_complete'";
            default -> screen(ONBOARDING_SCREENS.get(step));
        };
        if (step.conditionFiltered() && condition.routeCondition() != null) {
            return base + " AND toString(properties.condition) = '" + condition.routeCondition().name() + "'";
        }
        return base;
    }

    private static List<String> funnelEvents(FunnelType type) {
        return type == FunnelType.ROUTE
            ? List.of("route_candidates_view", "card_add", "route_start", "route_complete", "$screen", "quiz_complete")
            : List.of("$screen", "onboarding_complete");
    }

    private List<ConditionCompletion> conditionCompletion(MetricPeriod period) {
        Map<RouteCondition, long[]> counts = new EnumMap<>(RouteCondition.class);
        for (List<Object> row : postHog.query("SELECT toString(properties.condition) AS condition, "
            + distinctIf("event = 'route_start'", "toString(properties.route_id)") + ", "
            + distinctIf("event = 'route_complete'", "toString(properties.route_id)") + " "
            + "FROM events WHERE " + range(period.from(), period.to())
            + " AND event IN ('route_start', 'route_complete') GROUP BY condition LIMIT " + MAX_ROWS)) {
            RouteCondition condition = routeCondition(asString(row.get(0)));
            if (condition != null) {
                counts.put(condition, new long[] {asLong(row.get(1)), asLong(row.get(2))});
            }
        }
        return Arrays.stream(RouteCondition.values())
            .map(condition -> {
                long[] count = counts.getOrDefault(condition, new long[] {0, 0});
                return new ConditionCompletion(condition, count[0], count[1]);
            })
            .toList();
    }

    private Retention loadRetention(RetentionGroupBy groupBy, RetentionActivity activity, MetricPeriod period) {
        LocalDate today = today();
        // 가입 후 4주 차까지 보므로 가입 기간 끝에서 5주 뒤(또는 오늘)까지 활동을 읽는다
        LocalDate activityTo = period.to().plusWeeks(RetentionCalculator.WEEKS + 1L);
        if (activityTo.isAfter(today)) {
            activityTo = today;
        }
        String activityCondition = activity == RetentionActivity.ROUTE_START ? "event = 'route_start'" : ACTIVE;
        List<SignupUser> users = new ArrayList<>();
        for (List<Object> row : postHog.query("SELECT s.signup_date, a.user_id, a.active_dates, a.complete_dates "
            + "FROM (SELECT person_id, min(" + KST_DATE + ") AS signup_date FROM events "
            + "WHERE event = 'login_complete' AND toString(properties.is_new_user) = 'true' AND "
            + range(period.from(), period.to()) + " GROUP BY person_id) AS s "
            + "LEFT JOIN (SELECT person_id, max(toInt64OrNull(distinct_id)) AS user_id, "
            + "groupUniqArrayIf(" + KST_DATE + ", " + activityCondition + ") AS active_dates, "
            + "groupUniqArrayIf(" + KST_DATE + ", event = 'route_complete') AS complete_dates FROM events "
            + "WHERE " + range(period.from(), activityTo) + " GROUP BY person_id) AS a "
            + "ON s.person_id = a.person_id LIMIT " + MAX_ROWS)) {
            users.add(new SignupUser(asDate(row.get(0)), asNullableLong(row.get(1)), asDates(row.get(2)),
                asDates(row.get(3))));
        }
        Map<Long, JobGroup> jobGroups = groupBy == RetentionGroupBy.JOB
            ? userService.findFirstJobGroups(users.stream().map(SignupUser::userId).filter(Objects::nonNull).toList())
            : Map.of();
        return new Retention(now(), period.from(), period.to(), groupBy, activity,
            RetentionCalculator.rows(users, groupBy, period, today, jobGroups),
            RetentionCalculator.completionComparison(users, today));
    }

    private Engagement loadEngagement(MetricPeriod period) {
        String inRange = range(period.from(), period.to());
        List<Object> counts = singleRow("SELECT "
            + "countIf(event = 'notification_item_click'), "
            + "countIf(event = 'article_save' AND properties.talk_id IS NULL), "
            + "countIf(event = 'article_save' AND properties.talk_id IS NOT NULL), "
            + "countIf(event = 'smalltalk_card_click' AND properties.source = 'home'), "
            + "countIf(event = 'smalltalk_card_click' AND properties.source = 'smalltalk_list'), "
            + "countIf(event = 'share_click' AND properties.share_type = 'article_link'), "
            + "countIf(event = 'share_click' AND properties.share_type = 'arrival_card'), "
            + "countIf(event = 'error_view') "
            + "FROM events WHERE " + inRange + " AND event IN ('notification_item_click', 'article_save', "
            + "'smalltalk_card_click', 'share_click', 'error_view')");
        List<ErrorCodeCount> errorCodes = postHog.query("SELECT toString(properties.code) AS code, count() AS views "
                + "FROM events WHERE " + inRange + " AND event = 'error_view' "
                + "GROUP BY code ORDER BY views DESC LIMIT " + TOP_ERROR_CODES).stream()
            .map(row -> new ErrorCodeCount(asString(row.get(0)), asLong(row.get(1))))
            .toList();
        ContentReactions reactions = new ContentReactions(asLong(counts.get(1)), asLong(counts.get(2)),
            new SmalltalkCardClick(asLong(counts.get(3)), asLong(counts.get(4))),
            new ShareClick(asLong(counts.get(5)), asLong(counts.get(6))), asLong(counts.get(7)), errorCodes);
        return new Engagement(now(), period.from(), period.to(), pushClicks(inRange), asLong(counts.get(0)),
            pushPermission(inRange), categoryCardAdds(inRange), reactions);
    }

    private List<PushClick> pushClicks(String inRange) {
        Map<String, Long> clicks = new LinkedHashMap<>();
        PUSH_TYPES.forEach(type -> clicks.put(type, 0L));
        for (List<Object> row : postHog.query("SELECT toString(properties.push_type) AS push_type, count() "
            + "FROM events WHERE " + inRange + " AND event = 'push_open' GROUP BY push_type LIMIT " + MAX_ROWS)) {
            String type = asString(row.get(0));
            if (type != null) {
                clicks.put(type, asLong(row.get(1)));
            }
        }
        return clicks.entrySet().stream().map(entry -> new PushClick(entry.getKey(), entry.getValue())).toList();
    }

    private List<PushPermission> pushPermission(String inRange) {
        Map<String, long[]> results = new LinkedHashMap<>();
        results.put(ONBOARDING_SOURCE, new long[3]);
        for (List<Object> row : postHog.query("SELECT toString(properties.source) AS source, "
            + "toString(properties.result) AS result, count() FROM events WHERE " + inRange
            + " AND event = 'push_permission_result' GROUP BY source, result LIMIT " + MAX_ROWS)) {
            String source = asString(row.get(0));
            int index = permissionIndex(asString(row.get(1)));
            if (source == null || index < 0) {
                continue;
            }
            results.computeIfAbsent(source.toUpperCase(Locale.ROOT), ignored -> new long[3])[index] += asLong(row.get(2));
        }
        return results.entrySet().stream()
            .map(entry -> new PushPermission(entry.getKey(), entry.getValue()[0], entry.getValue()[1],
                entry.getValue()[2]))
            .toList();
    }

    /**
     * @return 허용 0, 거부 1, 건너뜀 2. 알 수 없는 값이면 -1
     */
    private static int permissionIndex(String result) {
        if (result == null) {
            return -1;
        }
        String value = result.toLowerCase(Locale.ROOT);
        if (value.startsWith("grant") || value.startsWith("allow")) {
            return 0;
        }
        if (value.startsWith("den")) {
            return 1;
        }
        return value.startsWith("skip") ? 2 : -1;
    }

    private List<CategoryCardAdd> categoryCardAdds(String inRange) {
        Map<String, Long> adds = new HashMap<>();
        for (List<Object> row : postHog.query("SELECT toString(properties.category) AS category, "
            + "countIf(event = 'card_add') - countIf(event = 'card_remove') FROM events WHERE " + inRange
            + " AND event IN ('card_add', 'card_remove') GROUP BY category LIMIT " + MAX_ROWS)) {
            String name = asString(row.get(0));
            if (name != null) {
                adds.put(name, asLong(row.get(1)));
            }
        }
        // 앱은 카테고리 이름을 보낸다. 서비스 카테고리 ID로 바꾸고 화면 순서대로 모두 준다
        return categoryMappingService.getActiveCategoryNames().entrySet().stream()
            .map(entry -> new CategoryCardAdd(entry.getKey(), entry.getValue(), adds.getOrDefault(entry.getValue(), 0L)))
            .toList();
    }

    /**
     * GROUP BY 없는 집계는 늘 한 행이다. 행이 없으면 PostHog 응답이 잘못된 것으로 본다.
     */
    private List<Object> singleRow(String hogQl) {
        List<List<Object>> rows = postHog.query(hogQl);
        if (rows.isEmpty()) {
            throw new BusinessException(MetricErrorCode.METRIC_SOURCE_UNAVAILABLE);
        }
        return rows.getFirst();
    }

    private static String distinctIf(String condition, String value) {
        return "count(DISTINCT if(" + condition + ", " + value + ", NULL))";
    }

    private static RouteCondition routeCondition(String value) {
        if (value == null) {
            return null;
        }
        try {
            return RouteCondition.valueOf(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static LocalDate mondayOf(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private record KpiCounts(long signups, long weeklyActive, long onboarded, long nicknameEntered,
                             long routesCompleted, long routesStarted, LocalDate firstDate) {
    }
}

package com.byarrival.domain.metric.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.byarrival.domain.category.service.CategoryMappingService;
import com.byarrival.domain.metric.client.PostHogQueryClient;
import com.byarrival.domain.metric.config.MetricProperties;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ActiveUsersPoint;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.CategoryCardAdd;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.ConditionUsers;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Engagement;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Funnel;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.FunnelStepUsers;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Overview;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.PushClick;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.PushPermission;
import com.byarrival.domain.metric.entity.ActiveUsersInterval;
import com.byarrival.domain.metric.entity.FunnelCondition;
import com.byarrival.domain.metric.entity.FunnelStep;
import com.byarrival.domain.metric.entity.FunnelType;
import com.byarrival.domain.route.entity.RouteCondition;
import com.byarrival.domain.user.service.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AdminMetricServiceTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    private final PostHogQueryClient postHog = mock(PostHogQueryClient.class);
    private final CategoryMappingService categoryMappingService = mock(CategoryMappingService.class);
    private final Clock clock = Clock.fixed(LocalDateTime.of(TODAY, LocalTime.of(9, 0))
        .atZone(KST).toInstant(), KST);
    private final AdminMetricService service = new AdminMetricService(postHog,
        new MetricCache(clock, new MetricProperties(new MetricProperties.PostHog("https://us.posthog.com", 1L, "key",
            Duration.ofSeconds(1), Duration.ofSeconds(1)), Duration.ofHours(1))),
        categoryMappingService, mock(UserService.class), clock);

    @Test
    void 퍼널은_도달한_마지막_단계로_단계별_인원을_누적한다() {
        given(postHog.query(anyString())).willAnswer(invocation -> {
            String query = invocation.getArgument(0);
            if (query.contains("windowFunnel")) {
                return rows(row(1, 5), row(3, 4), row(6, 2));
            }
            return rows(row("SUNNY", 10, 7), row("UNKNOWN", 1, 1));
        });

        Funnel funnel = service.funnel(FunnelType.ROUTE, FunnelCondition.SUNNY, TODAY.minusDays(6), TODAY);

        assertThat(funnel.steps()).extracting(FunnelStepUsers::step, FunnelStepUsers::users).containsExactly(
            tuple(FunnelStep.ROUTE_CANDIDATES_VIEW, 11L),
            tuple(FunnelStep.CARD_ADD, 6L),
            tuple(FunnelStep.ROUTE_START, 6L),
            tuple(FunnelStep.ROUTE_COMPLETE, 2L),
            tuple(FunnelStep.QUIZ_ENTER, 2L),
            tuple(FunnelStep.QUIZ_COMPLETE, 2L));
        assertThat(funnel.conditionCompletion()).hasSize(RouteCondition.values().length)
            .first().satisfies(completion -> {
                assertThat(completion.condition()).isEqualTo(RouteCondition.SUNNY);
                assertThat(completion.started()).isEqualTo(10);
                assertThat(completion.completed()).isEqualTo(7);
            });
        // 출발 이후 단계만 컨디션으로 거른다
        String funnelQuery = queries().stream().filter(query -> query.contains("windowFunnel")).findFirst().orElseThrow();
        assertThat(funnelQuery).contains("event = 'route_start' AND toString(properties.condition) = 'SUNNY'")
            .contains("event = 'route_candidates_view',");
    }

    @Test
    void 온보딩_퍼널은_컨디션을_쓰지_않고_컨디션별_완주율도_없다() {
        given(postHog.query(anyString())).willReturn(rows(row(8, 3)));

        Funnel funnel = service.funnel(FunnelType.ONBOARDING, FunnelCondition.RAINY, TODAY.minusDays(6), TODAY);

        assertThat(funnel.condition()).isEqualTo(FunnelCondition.ALL);
        assertThat(funnel.steps()).hasSize(8).allSatisfy(step -> assertThat(step.users()).isEqualTo(3));
        assertThat(funnel.conditionCompletion()).isEmpty();
        assertThat(queries()).hasSize(1).first().asString()
            .contains("properties.$screen_name = 'onboarding_nickname'")
            .contains("event = 'onboarding_complete'")
            .doesNotContain("RAINY");
    }

    @Test
    void 개요는_앞_기간_데이터가_다_모이지_않았으면_비교값을_주지_않고_빈_날짜는_0으로_채운다() {
        LocalDate from = TODAY.minusDays(6);
        given(postHog.query(anyString())).willAnswer(invocation -> {
            String query = invocation.getArgument(0);
            if (query.contains("min(")) {
                // 앞 기간(11.19~11.25) 조회에도 수집 시작일(11.24)이 돌아온다
                return rows(row(3, 45, 2, 4, 23, 28, "2026-11-24", 900));
            }
            if (query.contains("argMax")) {
                return rows(row("SUNNY", 9), row(null, 1));
            }
            return rows(row(from.toString(), 3), row(TODAY.toString(), 30));
        });

        Overview overview = service.overview(from, TODAY);

        assertThat(overview.kpis().newSignups().value()).isEqualTo(3);
        assertThat(overview.kpis().newSignups().previous()).isNull();
        assertThat(overview.kpis().routeCompletion().completed()).isEqualTo(23);
        assertThat(overview.kpis().routeCompletion().previousStarted()).isNull();
        assertThat(overview.dailyActiveUsers().interval()).isEqualTo(ActiveUsersInterval.DAY);
        assertThat(overview.dailyActiveUsers().points()).hasSize(7)
            .extracting(ActiveUsersPoint::users).containsExactly(3L, 0L, 0L, 0L, 0L, 0L, 30L);
        assertThat(overview.conditions()).extracting(ConditionUsers::condition, ConditionUsers::users)
            .containsExactly(tuple(RouteCondition.SUNNY, 9L), tuple(RouteCondition.NORMAL, 0L),
                tuple(RouteCondition.CLOUDY, 0L), tuple(RouteCondition.RAINY, 0L));
        assertThat(overview.updatedAt()).isEqualTo(LocalDateTime.of(TODAY, LocalTime.of(9, 0)));
    }

    @Test
    void 개요는_앞_기간_첫날부터_데이터가_있으면_비교값을_준다() {
        given(postHog.query(anyString())).willAnswer(invocation -> {
            String query = invocation.getArgument(0);
            if (query.contains("min(")) {
                return rows(row(3, 45, 2, 4, 23, 28, "2026-10-01", 900));
            }
            return rows();
        });

        Overview overview = service.overview(TODAY.minusDays(6), TODAY);

        assertThat(overview.kpis().weeklyActiveUsers().previous()).isEqualTo(45);
        assertThat(overview.kpis().onboarding().previousEntered()).isEqualTo(4);
    }

    @Test
    void 기간이_31일을_넘으면_활성_사용자를_월요일_시작_주_단위로_준다() {
        given(postHog.query(anyString())).willAnswer(invocation -> ((String) invocation.getArgument(0)).contains("min(")
            ? rows(row(0, 0, 0, 0, 0, 0, "1970-01-01", 0)) : rows());

        Overview overview = service.overview(LocalDate.of(2026, 9, 2), TODAY);

        assertThat(overview.dailyActiveUsers().interval()).isEqualTo(ActiveUsersInterval.WEEK);
        assertThat(overview.dailyActiveUsers().points().getFirst().date()).isEqualTo(LocalDate.of(2026, 8, 31));
        assertThat(overview.dailyActiveUsers().points().getLast().date()).isEqualTo(LocalDate.of(2026, 11, 30));
        // 이벤트가 없는 앞 기간은 PostHog가 1970-01-01을 주지만 비교값을 주지 않는다
        assertThat(overview.kpis().newSignups().previous()).isNull();
    }

    @Test
    void 알림_콘텐츠는_알려진_푸시_유형과_서비스_카테고리를_빠짐없이_준다() {
        Map<Long, String> categories = new LinkedHashMap<>();
        categories.put(1L, "경제·금융");
        categories.put(2L, "건강·생활");
        given(categoryMappingService.getActiveCategoryNames()).willReturn(categories);
        given(postHog.query(anyString())).willAnswer(invocation -> {
            String query = invocation.getArgument(0);
            if (query.contains("countIf(event = 'notification_item_click')")) {
                return rows(row(21, 3, 5, 2, 24, 2, 5, 7));
            }
            if (query.contains("properties.code")) {
                return rows(row("NETWORK", 6), row("SERVER", 1));
            }
            if (query.contains("push_type")) {
                return rows(row("ROUTE_READY", 4), row("MARKETING_CONSENT", 1));
            }
            if (query.contains("push_permission_result")) {
                return rows(row("onboarding", "granted", 2), row("my", "denied", 1), row("onboarding", "weird", 9));
            }
            return rows(row("경제·금융", 68), row("없는 카테고리", 3));
        });

        Engagement engagement = service.engagement(TODAY.minusDays(6), TODAY);

        assertThat(engagement.pushClicks()).hasSize(AdminMetricService.PUSH_TYPES.size() + 1);
        assertThat(engagement.pushClicks().getFirst()).isEqualTo(new PushClick("ROUTE_READY", 4));
        assertThat(engagement.pushClicks().getLast()).isEqualTo(new PushClick("MARKETING_CONSENT", 1));
        assertThat(engagement.notificationItemClicks()).isEqualTo(21);
        assertThat(engagement.pushPermission()).containsExactly(
            new PushPermission("ONBOARDING", 2, 0, 0), new PushPermission("MY", 0, 1, 0));
        assertThat(engagement.categoryCardAdds()).containsExactly(
            new CategoryCardAdd(1L, "경제·금융", 68), new CategoryCardAdd(2L, "건강·생활", 0));
        assertThat(engagement.contentReactions().articleSave()).isEqualTo(3);
        assertThat(engagement.contentReactions().smalltalkSave()).isEqualTo(5);
        assertThat(engagement.contentReactions().smalltalkCardClick().list()).isEqualTo(24);
        assertThat(engagement.contentReactions().shareClick().arrivalCard()).isEqualTo(5);
        assertThat(engagement.contentReactions().errorView()).isEqualTo(7);
        assertThat(engagement.contentReactions().errorCodes()).hasSize(2);
    }

    @Test
    void 같은_조건은_캐시된_값을_주고_PostHog를_다시_조회하지_않는다() {
        given(postHog.query(anyString())).willReturn(rows(row(1, 2)));

        Funnel first = service.funnel(FunnelType.ONBOARDING, FunnelCondition.ALL, null, null);
        Funnel second = service.funnel(FunnelType.ONBOARDING, FunnelCondition.ALL, null, null);

        assertThat(second).isSameAs(first);
        verify(postHog, times(1)).query(anyString());
    }

    private List<String> queries() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(postHog, atLeastOnce()).query(captor.capture());
        return captor.getAllValues();
    }

    @SafeVarargs
    private static List<List<Object>> rows(List<Object>... rows) {
        return new ArrayList<>(List.of(rows));
    }

    private static List<Object> row(Object... values) {
        return new ArrayList<>(Arrays.asList(values));
    }
}

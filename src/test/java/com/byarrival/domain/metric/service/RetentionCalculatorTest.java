package com.byarrival.domain.metric.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.byarrival.domain.metric.dto.response.AdminMetricResponses.CompletionComparison;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.RetentionCell;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.RetentionRow;
import com.byarrival.domain.metric.entity.RetentionGroupBy;
import com.byarrival.domain.metric.service.RetentionCalculator.SignupUser;
import com.byarrival.domain.user.entity.JobGroup;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RetentionCalculatorTest {

    // 월요일
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 2);

    @Test
    void 주_차는_가입일로부터_7일씩이고_끝난_주만_분모에_넣는다() {
        SignupUser early = user(MONDAY, 1L, Set.of(MONDAY.plusDays(7), MONDAY.plusDays(20)), Set.of());
        SignupUser late = user(MONDAY.plusDays(3), 2L, Set.of(MONDAY.plusDays(10)), Set.of());
        // 오늘이 가입일+14일이면 early는 1주 차가 끝났고(7~13일), late는 아직 끝나지 않았다(10~16일)
        LocalDate today = MONDAY.plusDays(14);

        RetentionRow row = RetentionCalculator.rows(List.of(early, late), RetentionGroupBy.SIGNUP_WEEK,
            new MetricPeriod(MONDAY, MONDAY.plusDays(6)), today, Map.of()).getFirst();

        assertThat(row.key()).isEqualTo("2026-11-02");
        assertThat(row.label()).isEqualTo("11.02 주");
        assertThat(row.size()).isEqualTo(2);
        assertThat(row.weeks()).containsExactly(
            new RetentionCell(1, 1, 1L),
            new RetentionCell(2, 0, null),
            new RetentionCell(3, 0, null),
            new RetentionCell(4, 0, null));
    }

    @Test
    void 가입_주는_월요일_시작이고_최근_7주만_준다() {
        MetricPeriod period = new MetricPeriod(MONDAY.minusWeeks(10), MONDAY.plusDays(2));

        List<RetentionRow> rows = RetentionCalculator.rows(List.of(), RetentionGroupBy.SIGNUP_WEEK, period,
            MONDAY.plusDays(3), Map.of());

        assertThat(rows).hasSize(7);
        assertThat(rows.getFirst().key()).isEqualTo(MONDAY.minusWeeks(6).toString());
        assertThat(rows.getLast().key()).isEqualTo(MONDAY.toString());
    }

    @Test
    void 직군은_처음_고른_직군으로_나누고_없으면_미선택이다() {
        SignupUser developer = user(MONDAY, 1L, Set.of(), Set.of());
        SignupUser unknown = user(MONDAY, null, Set.of(), Set.of());

        List<RetentionRow> rows = RetentionCalculator.rows(List.of(developer, unknown), RetentionGroupBy.JOB,
            new MetricPeriod(MONDAY, MONDAY), MONDAY.plusDays(1), Map.of(1L, JobGroup.IT_DATA));

        assertThat(rows).hasSize(JobGroup.values().length + 1);
        assertThat(rows).filteredOn(row -> row.key().equals("IT_DATA")).singleElement()
            .satisfies(row -> assertThat(row.size()).isEqualTo(1));
        assertThat(rows.getLast()).satisfies(row -> {
            assertThat(row.key()).isEqualTo("NONE");
            assertThat(row.label()).isEqualTo("미선택");
            assertThat(row.size()).isEqualTo(1);
        });
    }

    @Test
    void 가입_후_1주_안에_완주했는지로_나눠_1주_차_리텐션을_비교한다() {
        SignupUser completedAndBack = user(MONDAY, 1L, Set.of(MONDAY.plusDays(8)), Set.of(MONDAY.plusDays(6)));
        SignupUser completedLate = user(MONDAY, 2L, Set.of(), Set.of(MONDAY.plusDays(7)));
        SignupUser notFinished = user(MONDAY.plusDays(20), 3L, Set.of(), Set.of(MONDAY.plusDays(20)));
        LocalDate today = MONDAY.plusDays(14);

        CompletionComparison comparison = RetentionCalculator.completionComparison(
            List.of(completedAndBack, completedLate, notFinished), today);
        List<RetentionRow> rows = RetentionCalculator.rows(List.of(completedAndBack, completedLate, notFinished),
            RetentionGroupBy.COMPLETION, new MetricPeriod(MONDAY, MONDAY.plusDays(20)), today, Map.of());

        // 1주 차가 끝나지 않은 사람(notFinished)은 비교에서 뺀다
        assertThat(comparison.completed().size()).isEqualTo(1);
        assertThat(comparison.completed().retainedWeek1()).isEqualTo(1);
        assertThat(comparison.notCompleted().size()).isEqualTo(1);
        assertThat(comparison.notCompleted().retainedWeek1()).isZero();
        assertThat(rows).extracting(RetentionRow::key, RetentionRow::size)
            .containsExactly(tuple("COMPLETED", 2L),
                tuple("NOT_COMPLETED", 1L));
    }

    private static SignupUser user(LocalDate signupDate, Long userId, Set<LocalDate> active, Set<LocalDate> completed) {
        return new SignupUser(signupDate, userId, active, completed);
    }
}

package com.byarrival.domain.metric.service;

import com.byarrival.domain.metric.dto.response.AdminMetricResponses.CompletionComparison;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.CompletionRetention;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.RetentionCell;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.RetentionRow;
import com.byarrival.domain.metric.entity.CompletionGroup;
import com.byarrival.domain.metric.entity.RetentionGroupBy;
import com.byarrival.domain.user.entity.JobGroup;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 가입자별 활동 날짜로 리텐션 코호트 표를 만든다(ADM-S08-3).
 * k주 차는 가입일로부터 7k일째부터 7일이고, 그 7일이 어제까지 다 지난 사람만 분모에 넣는다.
 */
final class RetentionCalculator {

    static final int WEEKS = 4;
    static final int MAX_SIGNUP_WEEK_ROWS = 7;
    static final String NO_JOB_KEY = "NONE";
    static final String NO_JOB_LABEL = "미선택";

    private static final DateTimeFormatter WEEK_LABEL = DateTimeFormatter.ofPattern("MM.dd");

    private RetentionCalculator() {
    }

    /**
     * @param signupDate    가입일(KST)
     * @param userId        서버 회원 ID. PostHog에서 찾지 못했으면 null
     * @param activeDates   활동한 날짜(KST)
     * @param completeDates 노선을 완주한 날짜(KST)
     */
    record SignupUser(LocalDate signupDate, Long userId, Set<LocalDate> activeDates, Set<LocalDate> completeDates) {

        boolean completedInFirstWeek() {
            return completeDates.stream().anyMatch(date -> !date.isBefore(signupDate) && date.isBefore(signupDate.plusDays(7)));
        }

        boolean weekEnded(int week, LocalDate today) {
            return weekStart(week).plusDays(6).isBefore(today);
        }

        boolean activeIn(int week) {
            LocalDate start = weekStart(week);
            LocalDate end = start.plusDays(6);
            return activeDates.stream().anyMatch(date -> !date.isBefore(start) && !date.isAfter(end));
        }

        private LocalDate weekStart(int week) {
            return signupDate.plusDays(7L * week);
        }
    }

    static List<RetentionRow> rows(List<SignupUser> users, RetentionGroupBy groupBy, MetricPeriod period,
        LocalDate today, Map<Long, JobGroup> jobGroups) {
        Map<String, Group> groups = switch (groupBy) {
            case SIGNUP_WEEK -> bySignupWeek(users, period);
            case JOB -> byJob(users, jobGroups);
            case COMPLETION -> byCompletion(users);
        };
        return groups.entrySet().stream()
            .map(entry -> row(entry.getKey(), entry.getValue(), today))
            .toList();
    }

    static CompletionComparison completionComparison(List<SignupUser> users, LocalDate today) {
        long completedSize = 0;
        long completedRetained = 0;
        long notCompletedSize = 0;
        long notCompletedRetained = 0;
        for (SignupUser user : users) {
            if (!user.weekEnded(1, today)) {
                continue;
            }
            boolean retained = user.activeIn(1);
            if (user.completedInFirstWeek()) {
                completedSize++;
                completedRetained += retained ? 1 : 0;
            } else {
                notCompletedSize++;
                notCompletedRetained += retained ? 1 : 0;
            }
        }
        return new CompletionComparison(new CompletionRetention(completedSize, completedRetained),
            new CompletionRetention(notCompletedSize, notCompletedRetained));
    }

    private static Map<String, Group> bySignupWeek(List<SignupUser> users, MetricPeriod period) {
        LocalDate first = mondayOf(period.from());
        LocalDate last = mondayOf(period.to());
        // 기간이 길어도 최근 7주만 보여 준다
        LocalDate oldest = last.minusWeeks(MAX_SIGNUP_WEEK_ROWS - 1L);
        if (first.isBefore(oldest)) {
            first = oldest;
        }
        Map<String, Group> groups = new LinkedHashMap<>();
        for (LocalDate monday = first; !monday.isAfter(last); monday = monday.plusWeeks(1)) {
            groups.put(monday.toString(), new Group(monday.format(WEEK_LABEL) + " 주"));
        }
        for (SignupUser user : users) {
            Group group = groups.get(mondayOf(user.signupDate()).toString());
            if (group != null) {
                group.users.add(user);
            }
        }
        return groups;
    }

    private static Map<String, Group> byJob(List<SignupUser> users, Map<Long, JobGroup> jobGroups) {
        Map<String, Group> groups = new LinkedHashMap<>();
        for (JobGroup jobGroup : JobGroup.values()) {
            groups.put(jobGroup.name(), new Group(jobGroup.getDisplayName()));
        }
        groups.put(NO_JOB_KEY, new Group(NO_JOB_LABEL));
        for (SignupUser user : users) {
            JobGroup jobGroup = user.userId() == null ? null : jobGroups.get(user.userId());
            groups.get(jobGroup == null ? NO_JOB_KEY : jobGroup.name()).users.add(user);
        }
        return groups;
    }

    private static Map<String, Group> byCompletion(List<SignupUser> users) {
        Map<String, Group> groups = new LinkedHashMap<>();
        for (CompletionGroup completion : CompletionGroup.values()) {
            groups.put(completion.name(), new Group(completion.label()));
        }
        for (SignupUser user : users) {
            CompletionGroup completion = user.completedInFirstWeek()
                ? CompletionGroup.COMPLETED : CompletionGroup.NOT_COMPLETED;
            groups.get(completion.name()).users.add(user);
        }
        return groups;
    }

    private static RetentionRow row(String key, Group group, LocalDate today) {
        List<RetentionCell> cells = new ArrayList<>();
        for (int week = 1; week <= WEEKS; week++) {
            long eligible = 0;
            long active = 0;
            for (SignupUser user : group.users) {
                if (user.weekEnded(week, today)) {
                    eligible++;
                    active += user.activeIn(week) ? 1 : 0;
                }
            }
            cells.add(new RetentionCell(week, eligible, eligible == 0 ? null : active));
        }
        return new RetentionRow(key, group.label, group.users.size(), cells);
    }

    private static LocalDate mondayOf(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private static final class Group {

        private final String label;
        private final List<SignupUser> users = new ArrayList<>();

        private Group(String label) {
            this.label = label;
        }
    }
}

package com.byarrival.domain.metric.service;

import com.byarrival.domain.metric.client.PostHogQueryClient;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * HogQL 조각과 결과 값 변환. 쿼리에는 LocalDate와 코드에 정해 둔 문자열만 넣어 외부 입력이 끼어들지 않게 한다.
 */
final class HogQl {

    /** 이벤트 시각의 KST 날짜 */
    static final String KST_DATE = "toDate(toTimeZone(timestamp, 'Asia/Seoul'))";

    /** 활동으로 보는 이벤트. PostHog 내부 이벤트($identify 등)는 빼고 화면 조회($screen)는 넣는다 */
    static final String ACTIVE = "(NOT startsWith(event, '$') OR event = '$screen')";

    /** 고유 사용자. 로그인 전후 기록을 PostHog가 한 사람으로 합친 ID다 */
    static final String PERSON = "toString(person_id)";

    /** 조회 결과 행 상한. 지정하지 않으면 PostHog가 100행만 돌려준다. 이만큼 오면 클라이언트가 실패시킨다 */
    static final int MAX_ROWS = PostHogQueryClient.MAX_ROWS;

    private HogQl() {
    }

    /**
     * @return from 00:00부터 to 다음 날 00:00 전까지(KST) 이벤트 조건
     */
    static String range(LocalDate from, LocalDate to) {
        return "timestamp >= toDateTime('" + from + " 00:00:00', 'Asia/Seoul') AND timestamp < toDateTime('"
            + to.plusDays(1) + " 00:00:00', 'Asia/Seoul')";
    }

    static String date(LocalDate date) {
        return "toDate('" + date + "')";
    }

    static String screen(String screenName) {
        return "event = '$screen' AND properties.$screen_name = '" + screenName + "'";
    }

    static String quoted(Collection<String> values) {
        return String.join(", ", values.stream().map(value -> "'" + value + "'").toList());
    }

    static long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    static Long asNullableLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    static String asString(Object value) {
        return value == null ? null : value.toString();
    }

    static LocalDate asDate(Object value) {
        return value == null ? null : LocalDate.parse(value.toString());
    }

    static Set<LocalDate> asDates(Object value) {
        Set<LocalDate> dates = new HashSet<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    dates.add(LocalDate.parse(item.toString()));
                }
            }
        }
        return dates;
    }
}

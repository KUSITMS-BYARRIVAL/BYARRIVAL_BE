package com.byarrival.domain.metric.client;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.metric.config.MetricProperties;
import com.byarrival.domain.metric.exception.MetricErrorCode;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * PostHog Query API로 HogQL을 실행한다. 실패하면 지표 조회 실패(503)로 바꾼다.
 */
@Slf4j
@Component
public class PostHogQueryClient {

    /** 한 번에 받는 결과 행 상한. 쿼리에 LIMIT으로 넣고, 이만큼 오면 잘린 것으로 보고 실패시킨다 */
    public static final int MAX_ROWS = 50_000;

    /**
     * PostHog는 같은 쿼리 결과를 최대 몇 시간 캐시한다. 서버가 이미 1시간 캐시하므로 PostHog 캐시는 쓰지 않고 매번 계산한다.
     * 그래야 응답의 updatedAt(가져온 시각)이 실제 계산 시각과 같다.
     */
    static final String REFRESH_MODE = "force_blocking";

    private static final int MAX_LOGGED_BODY_LENGTH = 300;

    private final RestClient restClient;
    private final MetricProperties.PostHog properties;

    @Autowired
    public PostHogQueryClient(MetricProperties metricProperties) {
        this(metricProperties, RestClient.builder().requestFactory(requestFactory(metricProperties.posthog())));
    }

    PostHogQueryClient(MetricProperties metricProperties, RestClient.Builder builder) {
        this.properties = metricProperties.posthog();
        this.restClient = builder.baseUrl(properties.host()).build();
    }

    private static SimpleClientHttpRequestFactory requestFactory(MetricProperties.PostHog properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        return requestFactory;
    }

    /**
     * @return 결과 행 목록. 각 행은 SELECT 순서대로 값이 들어 있다(숫자는 Number, 날짜는 yyyy-MM-dd 문자열, 배열은 List)
     */
    public List<List<Object>> query(String hogQl) {
        if (!properties.configured()) {
            throw new BusinessException(MetricErrorCode.METRIC_SOURCE_NOT_CONFIGURED);
        }
        try {
            QueryResponse response = restClient.post()
                .uri("/api/projects/{projectId}/query/", properties.projectId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.personalApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", Map.of("kind", "HogQLQuery", "query", hogQl), "refresh", REFRESH_MODE))
                .retrieve()
                .body(QueryResponse.class);
            if (response == null || response.results() == null) {
                log.warn("[PostHog] 조회 응답에 결과가 없음");
                throw new BusinessException(MetricErrorCode.METRIC_SOURCE_UNAVAILABLE);
            }
            // 일부 행만 받은 결과로 지표를 만들면 틀린 숫자가 정상처럼 보이므로 실패시킨다
            if (Boolean.TRUE.equals(response.hasMore()) || response.results().size() >= MAX_ROWS) {
                log.warn("[PostHog] 결과가 {}행 상한에 걸려 잘림", MAX_ROWS);
                throw new BusinessException(MetricErrorCode.METRIC_RESULT_TOO_LARGE);
            }
            return response.results();
        } catch (RestClientResponseException e) {
            log.warn("[PostHog] 조회 실패 status={} body={}", e.getStatusCode().value(),
                truncate(e.getResponseBodyAsString()));
            throw new BusinessException(MetricErrorCode.METRIC_SOURCE_UNAVAILABLE);
        } catch (RestClientException e) {
            log.warn("[PostHog] 조회 실패: {}", e.getMessage());
            throw new BusinessException(MetricErrorCode.METRIC_SOURCE_UNAVAILABLE);
        }
    }

    private static String truncate(String body) {
        if (body == null || body.length() <= MAX_LOGGED_BODY_LENGTH) {
            return body;
        }
        return body.substring(0, MAX_LOGGED_BODY_LENGTH) + "…";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record QueryResponse(List<List<Object>> results, Boolean hasMore) {
    }
}

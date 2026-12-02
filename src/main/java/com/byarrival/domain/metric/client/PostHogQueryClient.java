package com.byarrival.domain.metric.client;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.metric.config.MetricProperties;
import com.byarrival.domain.metric.exception.MetricErrorCode;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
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

    private static final int MAX_LOGGED_BODY_LENGTH = 300;

    private final RestClient restClient;
    private final MetricProperties.PostHog properties;

    public PostHogQueryClient(MetricProperties metricProperties) {
        this.properties = metricProperties.posthog();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder()
            .baseUrl(properties.host())
            .requestFactory(requestFactory)
            .build();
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
                .body(Map.of("query", Map.of("kind", "HogQLQuery", "query", hogQl)))
                .retrieve()
                .body(QueryResponse.class);
            if (response == null || response.results() == null) {
                log.warn("[PostHog] 조회 응답에 결과가 없음");
                throw new BusinessException(MetricErrorCode.METRIC_SOURCE_UNAVAILABLE);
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
    record QueryResponse(List<List<Object>> results) {
    }
}

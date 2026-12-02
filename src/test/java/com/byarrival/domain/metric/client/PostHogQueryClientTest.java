package com.byarrival.domain.metric.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.metric.config.MetricProperties;
import com.byarrival.domain.metric.exception.MetricErrorCode;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class PostHogQueryClientTest {

    private static final String QUERY_URL = "https://us.posthog.com/api/projects/766545/query/";

    @Test
    void 키와_함께_PostHog_캐시를_쓰지_않도록_요청하고_결과_행을_돌려준다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(QUERY_URL))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer phx_test"))
            .andExpect(jsonPath("$.refresh").value("force_blocking"))
            .andExpect(jsonPath("$.query.kind").value("HogQLQuery"))
            .andExpect(jsonPath("$.query.query").value("SELECT 1"))
            .andRespond(withSuccess("{\"results\":[[3,\"2026-11-26\"]],\"hasMore\":false,\"is_cached\":false}",
                MediaType.APPLICATION_JSON));

        List<List<Object>> rows = client(builder, "phx_test").query("SELECT 1");

        assertThat(rows).containsExactly(List.of(3, "2026-11-26"));
        server.verify();
    }

    @Test
    void 결과가_잘렸으면_부분_결과를_주지_않고_실패한다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(QUERY_URL))
            .andRespond(withSuccess("{\"results\":[[1]],\"hasMore\":true}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client(builder, "phx_test").query("SELECT 1"))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(MetricErrorCode.METRIC_RESULT_TOO_LARGE);
    }

    @Test
    void PostHog가_실패하면_지표_조회_실패로_바꾼다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(QUERY_URL))
            .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .body("{\"code\":\"api_queries_budget_exceeded\"}").contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client(builder, "phx_test").query("SELECT 1"))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(MetricErrorCode.METRIC_SOURCE_UNAVAILABLE);
    }

    @Test
    void 키가_없으면_PostHog를_부르지_않는다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        assertThatThrownBy(() -> client(builder, " ").query("SELECT 1"))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(MetricErrorCode.METRIC_SOURCE_NOT_CONFIGURED);
        server.verify();
    }

    private static PostHogQueryClient client(RestClient.Builder builder, String key) {
        return new PostHogQueryClient(new MetricProperties(new MetricProperties.PostHog("https://us.posthog.com",
            766545L, key, Duration.ofSeconds(1), Duration.ofSeconds(1)), Duration.ofHours(1)), builder);
    }
}

package com.byarrival.domain.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.byarrival.domain.admin.security.AdminCookieFactory;
import com.byarrival.support.TestcontainersConfig;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실제 보안 필터로 어드민 지표 API의 인증·기간 검증·데이터 출처 미설정 응답을 확인한다.
 * 테스트에는 PostHog 키가 없으므로 PostHog를 부르지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@Transactional
class AdminMetricFlowIntegrationTest {

    private static final String METRICS = "/api/admin/metrics";
    private static final String PASSWORD = "correct-password";
    private static final String PASSWORD_HASH = new BCryptPasswordEncoder(4).encode(PASSWORD);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie cookie;

    @BeforeEach
    void setUp() throws Exception {
        String email = "ops-" + UUID.randomUUID() + "@example.com";
        jdbcTemplate.update("INSERT INTO admin_account (email, password_hash, name) VALUES (?, ?, '운영자')",
            email, PASSWORD_HASH);
        cookie = login(email);
    }

    @Test
    void 로그인하지_않으면_지표를_볼_수_없다() throws Exception {
        mockMvc.perform(get(METRICS + "/overview"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void 기간이_92일을_넘으면_400이다() throws Exception {
        mockMvc.perform(get(METRICS + "/retention").param("from", "2026-01-01").param("to", "2026-04-03").cookie(cookie))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("METRIC_INVALID_PERIOD"));
        mockMvc.perform(get(METRICS + "/engagement").param("from", "2026-02-02").param("to", "2026-02-01").cookie(cookie))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("METRIC_INVALID_PERIOD"));
    }

    @Test
    void 알_수_없는_퍼널_종류는_400이다() throws Exception {
        mockMvc.perform(get(METRICS + "/funnel").param("type", "CHECKOUT").cookie(cookie))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void PostHog_키가_없으면_네_탭_모두_503이다() throws Exception {
        for (String tab : new String[] {"overview", "funnel", "retention", "engagement"}) {
            mockMvc.perform(get(METRICS + "/" + tab).cookie(cookie))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("METRIC_SOURCE_NOT_CONFIGURED"));
        }
    }

    @Test
    void 지표_응답_스키마는_다른_어드민_응답과_이름이_겹치지_않는다() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.components.schemas.AdminMetricOverview.properties.kpis.$ref")
                .value("#/components/schemas/AdminMetricKpis"))
            .andExpect(jsonPath("$.components.schemas.AdminMetricRetentionRow.properties.weeks.items.$ref")
                .value("#/components/schemas/AdminMetricRetentionCell"))
            .andExpect(jsonPath("$.paths['/api/admin/metrics/funnel'].get").exists());
    }

    private Cookie login(String email) throws Exception {
        String setCookie = mockMvc.perform(post("/api/admin/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);
        String pair = setCookie.substring(0, setCookie.indexOf(';'));
        return new Cookie(AdminCookieFactory.COOKIE_NAME, pair.substring(pair.indexOf('=') + 1));
    }
}

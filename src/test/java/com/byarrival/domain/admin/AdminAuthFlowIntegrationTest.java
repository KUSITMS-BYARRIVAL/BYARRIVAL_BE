package com.byarrival.domain.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.byarrival.domain.admin.security.AdminCookieFactory;
import com.byarrival.domain.auth.service.TokenService;
import com.byarrival.domain.user.entity.SocialProvider;
import com.byarrival.domain.user.entity.User;
import com.byarrival.domain.user.repository.UserRepository;
import com.byarrival.support.TestcontainersConfig;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 실제 DB와 보안 필터로 어드민 로그인·접근 제어를 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
@TestPropertySource(properties = "admin.auth.allowed-origins=https://admin.example.com")
class AdminAuthFlowIntegrationTest {

    private static final String LOGIN = "/api/admin/auth/login";
    private static final String ME = "/api/admin/auth/me";
    private static final String LOGOUT = "/api/admin/auth/logout";
    private static final String PASSWORD = "correct-password";
    // 테스트마다 BCrypt를 다시 돌리지 않게 한 번만 만든다
    private static final String PASSWORD_HASH = new BCryptPasswordEncoder(4).encode(PASSWORD);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TokenService tokenService;

    private String email;

    @BeforeEach
    void setUp() {
        email = "ops-" + UUID.randomUUID() + "@example.com";
        jdbcTemplate.update(
            "INSERT INTO admin_account (email, password_hash, name) VALUES (?, ?, '운영자')",
            email, PASSWORD_HASH);
    }

    @Test
    void 로그인하면_HttpOnly_쿠키를_주고_본문에는_토큰을_넣지_않는다() throws Exception {
        MvcResult result = login(email, PASSWORD)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.email").value(email))
            .andExpect(jsonPath("$.data.name").value("운영자"))
            .andExpect(jsonPath("$.data.role").value("OPERATOR"))
            .andExpect(jsonPath("$.data.token").doesNotExist())
            .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        // 어드민 웹이 다른 주소라 HTTPS에서는 SameSite=None으로 발급해야 쿠키가 함께 간다
        assertThat(setCookie).contains(AdminCookieFactory.COOKIE_NAME + "=", "HttpOnly", "Secure", "SameSite=None",
            "Path=/api/admin", "Max-Age=86400");
    }

    @Test
    void 쿠키로_내_정보를_조회하고_이메일_대소문자는_구분하지_않는다() throws Exception {
        Cookie cookie = loginCookie(email.toUpperCase());

        mockMvc.perform(get(ME).cookie(cookie))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.email").value(email))
            .andExpect(jsonPath("$.data.name").value("운영자"));
    }

    @Test
    void 이름_없이_등록한_어드민은_admin_뒤에_다음_번호가_붙는다() throws Exception {
        String first = insertWithoutName();
        String second = insertWithoutName();

        assertThat(first).matches("admin\\d+");
        assertThat(second).matches("admin\\d+");
        assertThat(number(second)).isGreaterThan(number(first));

        String email = "auto-" + UUID.randomUUID() + "@example.com";
        jdbcTemplate.update("INSERT INTO admin_account (email, password_hash) VALUES (?, ?)", email, PASSWORD_HASH);
        String name = jdbcTemplate.queryForObject("SELECT name FROM admin_account WHERE email = ?", String.class,
            email);
        mockMvc.perform(get(ME).cookie(loginCookie(email)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value(name));
    }

    @Test
    void 이름을_빈칸으로_등록할_수_없다() {
        assertThatThrownBy(() -> jdbcTemplate.update(
            "INSERT INTO admin_account (email, password_hash, name) VALUES (?, ?, '  ')",
            "blank-name-" + UUID.randomUUID() + "@example.com", PASSWORD_HASH))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 비밀번호가_틀리거나_없는_이메일이면_같은_오류다() throws Exception {
        login(email, "wrong-password")
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_FAILED"));
        login("nobody-" + UUID.randomUUID() + "@example.com", PASSWORD)
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_FAILED"))
            .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void 이메일_형식이_틀리면_400이다() throws Exception {
        login("not-email", PASSWORD)
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    void 틀릴_때마다_실패_횟수와_남은_시도_횟수를_알려_준다() throws Exception {
        for (int failed = 1; failed <= 4; failed++) {
            login(email, "wrong-password")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_FAILED"))
                .andExpect(jsonPath("$.data.failedCount").value(failed))
                .andExpect(jsonPath("$.data.maxFailures").value(5))
                .andExpect(jsonPath("$.data.remainingAttempts").value(5 - failed));
        }
    }

    @Test
    void 다섯_번_틀리면_10분_동안_잠기고_맞는_비밀번호도_막는다() throws Exception {
        for (int i = 0; i < 4; i++) {
            login(email, "wrong-password").andExpect(status().isUnauthorized());
        }

        login(email, "wrong-password")
            .andExpect(status().isLocked())
            .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_LOCKED"))
            .andExpect(jsonPath("$.data.lockedUntil").exists())
            .andExpect(jsonPath("$.data.remainingSeconds").value(600));
        login(email, PASSWORD)
            .andExpect(status().isLocked())
            .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_LOCKED"));
    }

    @Test
    void 잠금이_풀리면_다시_로그인할_수_있고_실패_횟수는_처음부터_센다() throws Exception {
        jdbcTemplate.update("UPDATE admin_account SET failed_login_count = 5, "
            + "locked_until = (now() AT TIME ZONE 'Asia/Seoul') - INTERVAL '1 minute' WHERE email = ?", email);

        login(email, "wrong-password")
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.data.failedCount").value(1));
        login(email, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void 로그인에_성공하면_실패_횟수가_초기화된다() throws Exception {
        login(email, "wrong-password").andExpect(status().isUnauthorized());
        login(email, "wrong-password").andExpect(status().isUnauthorized());

        login(email, PASSWORD).andExpect(status().isOk());

        login(email, "wrong-password")
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.data.failedCount").value(1))
            .andExpect(jsonPath("$.data.remainingAttempts").value(4));
    }

    @Test
    void 동시에_틀려도_실패_횟수를_빠짐없이_세고_다섯_번째에서_잠근다() throws Exception {
        int requests = 8;
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            results.add(executor.submit(() -> {
                start.await();
                return login(email, "wrong-password").andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get(60, TimeUnit.SECONDS));
        }
        executor.shutdown();

        assertThat(statuses).filteredOn(status -> status == 401).hasSize(4);
        assertThat(statuses).filteredOn(status -> status == 423).hasSize(4);
        assertThat(jdbcTemplate.queryForObject(
            "SELECT failed_login_count FROM admin_account WHERE email = ?", Integer.class, email)).isEqualTo(5);
    }

    @Test
    void 쿠키_없이_호출하면_401이다() throws Exception {
        mockMvc.perform(get(ME))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void 위조한_쿠키는_401이다() throws Exception {
        mockMvc.perform(get(ME).cookie(new Cookie(AdminCookieFactory.COOKIE_NAME, "forged.token.value")))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void 앱_회원_토큰으로는_어드민에_접근할_수_없다() throws Exception {
        String appToken = appToken();

        mockMvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + appToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(get(ME).cookie(new Cookie(AdminCookieFactory.COOKIE_NAME, appToken)))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void 어드민_토큰으로는_앱_API에_접근할_수_없다() throws Exception {
        Cookie cookie = loginCookie(email);

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + cookie.getValue()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void 로그아웃하면_쿠키를_지우고_이전_토큰을_쓸_수_없다() throws Exception {
        Cookie cookie = loginCookie(email);

        MvcResult result = mockMvc.perform(post(LOGOUT).cookie(cookie))
            .andExpect(status().isOk())
            .andReturn();

        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
        mockMvc.perform(get(ME).cookie(cookie)).andExpect(status().isUnauthorized());
    }

    @Test
    void 비활성화한_계정은_로그인도_기존_토큰도_막힌다() throws Exception {
        Cookie cookie = loginCookie(email);
        jdbcTemplate.update("UPDATE admin_account SET active = FALSE WHERE email = ?", email);

        mockMvc.perform(get(ME).cookie(cookie)).andExpect(status().isUnauthorized());
        login(email, PASSWORD).andExpect(jsonPath("$.code").value("ADMIN_LOGIN_FAILED"));
    }

    @Test
    void 허용한_어드민_웹은_쿠키를_포함해_호출할_수_있다() throws Exception {
        mockMvc.perform(options(LOGIN)
                .header(HttpHeaders.ORIGIN, "https://admin.example.com")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Content-Type"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://admin.example.com"))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void 허용하지_않은_사이트의_요청은_쿠키가_있어도_막는다() throws Exception {
        Cookie cookie = loginCookie(email);

        mockMvc.perform(post(LOGOUT).cookie(cookie).header(HttpHeaders.ORIGIN, "https://evil.example.com"))
            .andExpect(status().isForbidden());
        mockMvc.perform(get(ME).cookie(cookie)).andExpect(status().isOk());
    }

    @Test
    void 다른_사이트의_폼_전송이나_Origin이_null인_변경_요청은_쿠키가_있어도_인증_전에_막는다() throws Exception {
        Cookie cookie = loginCookie(email);

        // SameSite=None이라 쿠키는 실려 오지만, 허용하지 않은 Origin이면 본문 없는 변경 API도 통과하지 못한다
        for (String origin : new String[]{"https://evil.example.com", "null"}) {
            mockMvc.perform(post("/api/admin/articles/1/restore").cookie(cookie)
                    .header(HttpHeaders.ORIGIN, origin)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isForbidden());
        }
    }

    private Cookie loginCookie(String loginEmail) throws Exception {
        String setCookie = login(loginEmail, PASSWORD).andExpect(status().isOk()).andReturn()
            .getResponse().getHeader(HttpHeaders.SET_COOKIE);
        String pair = setCookie.substring(0, setCookie.indexOf(';'));
        return new Cookie(AdminCookieFactory.COOKIE_NAME, pair.substring(pair.indexOf('=') + 1));
    }

    private ResultActions login(String loginEmail, String password) throws Exception {
        return mockMvc.perform(post(LOGIN)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(loginEmail, password)));
    }

    private String appToken() {
        Long userId = userRepository.save(User.signUp(SocialProvider.KAKAO, UUID.randomUUID().toString())).getId();
        return tokenService.issue(userId).accessToken();
    }

    private String insertWithoutName() {
        return jdbcTemplate.queryForObject(
            "INSERT INTO admin_account (email, password_hash) VALUES (?, ?) RETURNING name", String.class,
            "auto-" + UUID.randomUUID() + "@example.com", PASSWORD_HASH);
    }

    private static long number(String adminName) {
        return Long.parseLong(adminName.substring("admin".length()));
    }
}

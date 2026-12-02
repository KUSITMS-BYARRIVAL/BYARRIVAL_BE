package com.byarrival.domain.admin.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class AdminAuthPropertiesTest {

    private static final Duration SESSION = Duration.ofHours(24);

    @Test
    void SameSite를_비워_두면_HTTPS는_None_http는_Lax로_둔다() {
        assertThat(properties(true, null).cookieSameSite()).isEqualTo("None");
        assertThat(properties(true, " ").cookieSameSite()).isEqualTo("None");
        assertThat(properties(false, null).cookieSameSite()).isEqualTo("Lax");
    }

    @Test
    void SameSite는_대소문자와_상관없이_받아_표준_표기로_바꾼다() {
        assertThat(properties(true, "lax").cookieSameSite()).isEqualTo("Lax");
        assertThat(properties(true, "STRICT").cookieSameSite()).isEqualTo("Strict");
        assertThat(properties(true, "none").cookieSameSite()).isEqualTo("None");
    }

    @Test
    void Secure_없이_SameSite_None은_쓸_수_없다() {
        assertThatThrownBy(() -> properties(false, "None"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("cookie-secure=true");
    }

    @Test
    void 정해진_값이_아닌_SameSite는_쓸_수_없다() {
        assertThatThrownBy(() -> properties(true, "Loose"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Strict, Lax, None");
    }

    private AdminAuthProperties properties(boolean secure, String sameSite) {
        return new AdminAuthProperties(SESSION, secure, sameSite, List.of("https://admin.example.com"));
    }
}

package com.byarrival.domain.admin.config;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * 어드민 로그인 설정.
 *
 * @param sessionValidity  로그인 유지 시간(토큰과 쿠키의 유효기간)
 * @param cookieSecure     HTTPS에서만 쿠키를 보낸다
 * @param cookieSameSite   쿠키의 SameSite. 비워 두면 HTTPS면 None(다른 주소의 어드민 웹이 쿠키를 보낼 수 있게),
 *                         http면 Lax로 둔다. 브라우저는 Secure가 없는 None 쿠키를 받지 않는다
 * @param allowedOrigins   쿠키를 함께 보낼 수 있는 어드민 웹 주소
 */
@ConfigurationProperties(prefix = "admin.auth")
public record AdminAuthProperties(
    Duration sessionValidity,
    boolean cookieSecure,
    String cookieSameSite,
    List<String> allowedOrigins
) {

    private static final Set<String> SAME_SITE_VALUES = Set.of("Strict", "Lax", "None");

    public AdminAuthProperties {
        if (sessionValidity == null || !sessionValidity.isPositive()) {
            throw new IllegalArgumentException("admin.auth.session-validity는 0보다 커야 합니다.");
        }
        cookieSameSite = sameSite(cookieSameSite, cookieSecure);
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        if (allowedOrigins.contains("*")) {
            throw new IllegalArgumentException("admin.auth.allowed-origins에는 정확한 주소만 넣을 수 있습니다.");
        }
    }

    private static String sameSite(String value, boolean secure) {
        if (!StringUtils.hasText(value)) {
            return secure ? "None" : "Lax";
        }
        String normalized = StringUtils.capitalize(value.strip().toLowerCase(Locale.ROOT));
        if (!SAME_SITE_VALUES.contains(normalized)) {
            throw new IllegalArgumentException("admin.auth.cookie-same-site는 Strict, Lax, None 중 하나여야 합니다.");
        }
        if ("None".equals(normalized) && !secure) {
            throw new IllegalArgumentException(
                "admin.auth.cookie-same-site=None은 cookie-secure=true일 때만 쓸 수 있습니다. http로 테스트할 때는 Lax로 두세요.");
        }
        return normalized;
    }
}

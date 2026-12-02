package com.byarrival.domain.admin.security;

import com.byarrival.domain.admin.config.AdminAuthProperties;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 어드민 토큰 쿠키. JS가 읽지 못하게 HttpOnly로 둔다.
 * 어드민 웹이 API와 다른 주소라 HTTPS에서는 SameSite=None으로 발급한다(설정: admin.auth.cookie-same-site).
 * 다른 사이트에서 이 쿠키로 보내는 변경 요청은 허용 Origin 검사(CORS)가 막는다.
 */
@Component
@RequiredArgsConstructor
public class AdminCookieFactory {

    public static final String COOKIE_NAME = "admin_access_token";
    private static final String COOKIE_PATH = "/api/admin";

    private final AdminAuthProperties properties;

    public ResponseCookie create(String token) {
        return cookie(token, properties.sessionValidity());
    }

    public ResponseCookie clear() {
        return cookie("", Duration.ZERO);
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE_NAME, value)
            .httpOnly(true)
            .secure(properties.cookieSecure())
            .sameSite(properties.cookieSameSite())
            .path(COOKIE_PATH)
            .maxAge(maxAge)
            .build();
    }
}

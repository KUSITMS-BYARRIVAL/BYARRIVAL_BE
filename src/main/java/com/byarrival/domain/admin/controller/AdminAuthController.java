package com.byarrival.domain.admin.controller;

import com.byarrival.common.response.ApiResponse;
import com.byarrival.domain.admin.dto.request.AdminLoginRequest;
import com.byarrival.domain.admin.dto.response.AdminResponse;
import com.byarrival.domain.admin.security.AdminCookieFactory;
import com.byarrival.domain.admin.security.AdminPrincipal;
import com.byarrival.domain.admin.service.AdminAuthService;
import com.byarrival.domain.admin.service.AdminAuthService.LoginResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin Auth", description = "어드민 로그인")
@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
public class AdminAuthController {

    private final AdminAuthService adminAuthService;
    private final AdminCookieFactory cookieFactory;

    @Operation(summary = "어드민 로그인",
        description = "성공하면 HttpOnly 쿠키로 토큰을 준다. 웹은 요청에 credentials: include를 넣는다. "
            + "비밀번호를 연속 5회 틀리면 10분 동안 잠기고, 잠긴 동안에는 맞는 비밀번호도 423이다. "
            + "로그인에 성공하면 실패 횟수가 초기화된다.")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "로그인 성공"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
            description = "이메일·비밀번호가 맞지 않음. 비밀번호가 틀렸으면 data에 실패 횟수와 남은 시도 횟수가 온다. "
                + "없는 이메일이면 data가 없다.",
            content = @Content(mediaType = "application/json", examples = @ExampleObject(name = "비밀번호 틀림", value = """
                {"success":false,"code":"ADMIN_LOGIN_FAILED","message":"이메일 또는 비밀번호가 맞지 않습니다.",
                 "data":{"failedCount":2,"maxFailures":5,"remainingAttempts":3}}"""))),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "423",
            description = "잠김. 5번째로 틀린 요청과 잠긴 동안의 모든 로그인 요청. data에 잠금 해제 시각과 남은 초가 온다.",
            content = @Content(mediaType = "application/json", examples = @ExampleObject(name = "잠김", value = """
                {"success":false,"code":"ADMIN_LOGIN_LOCKED",
                 "message":"로그인을 여러 번 실패해 잠시 로그인할 수 없습니다. 잠금이 풀린 뒤 다시 시도해 주세요.",
                 "data":{"lockedUntil":"2026-12-02T10:10:00","remainingSeconds":600}}""")))
    })
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AdminResponse>> login(@Valid @RequestBody AdminLoginRequest request) {
        LoginResult result = adminAuthService.login(request.email(), request.password());
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, cookieFactory.create(result.token()).toString())
            .body(ApiResponse.ok(AdminResponse.from(result.admin())));
    }

    @Operation(summary = "로그인한 어드민 정보", description = "새로고침 때 로그인 상태를 확인한다. 만료됐으면 401이다.")
    @GetMapping("/me")
    public ApiResponse<AdminResponse> me(@AuthenticationPrincipal AdminPrincipal admin) {
        return ApiResponse.ok(AdminResponse.from(admin));
    }

    @Operation(summary = "어드민 로그아웃", description = "쿠키를 지우고 이 계정에 발급한 토큰을 모두 무효로 만든다.")
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@AuthenticationPrincipal AdminPrincipal admin) {
        adminAuthService.logout(admin.id());
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, cookieFactory.clear().toString())
            .body(ApiResponse.ok());
    }
}

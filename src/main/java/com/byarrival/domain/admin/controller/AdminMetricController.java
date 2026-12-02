package com.byarrival.domain.admin.controller;

import com.byarrival.common.response.ApiResponse;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Engagement;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Funnel;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Overview;
import com.byarrival.domain.metric.dto.response.AdminMetricResponses.Retention;
import com.byarrival.domain.metric.entity.FunnelCondition;
import com.byarrival.domain.metric.entity.FunnelType;
import com.byarrival.domain.metric.entity.RetentionActivity;
import com.byarrival.domain.metric.entity.RetentionGroupBy;
import com.byarrival.domain.metric.service.AdminMetricService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin Metric", description = "어드민 지표(ADM-S08). 데이터 출처는 PostHog이고 1시간마다 갱신한다")
@RestController
@RequestMapping("/api/admin/metrics")
@RequiredArgsConstructor
public class AdminMetricController {

    private static final String PERIOD = " 기간(from·to, KST 날짜, 둘 다 포함)을 보내지 않으면 오늘까지 최근 30일이고 최대 92일이다."
        + " 같은 조건은 1시간 동안 같은 값을 주며 updatedAt이 그 데이터를 가져온 시각이다."
        + " PostHog 조회에 실패하면 503(METRIC_SOURCE_UNAVAILABLE)이다. 운영자만 접근한다.";

    private final AdminMetricService adminMetricService;

    @Operation(summary = "개요 지표", description = "신규 가입·주간 활성 사용자·온보딩 완료율·노선 완주율(이번 기간과 앞 기간),"
        + " 활성 사용자 차트, 컨디션 선택 비율. 앞 기간 데이터가 다 모이지 않았으면 previous는 null이다." + PERIOD)
    @GetMapping("/overview")
    public ApiResponse<Overview> overview(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(adminMetricService.overview(from, to));
    }

    @Operation(summary = "퍼널 지표", description = "type은 ROUTE(기본) 또는 ONBOARDING. condition은 ROUTE일 때만 쓰며"
        + " 출발 이후 단계만 그 컨디션 노선으로 센다. 단계별 인원만 주며 전환율은 화면에서 계산한다." + PERIOD)
    @GetMapping("/funnel")
    public ApiResponse<Funnel> funnel(
        @RequestParam(defaultValue = "ROUTE") FunnelType type,
        @RequestParam(defaultValue = "ALL") FunnelCondition condition,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(adminMetricService.funnel(type, condition, from, to));
    }

    @Operation(summary = "리텐션 지표", description = "기간은 가입 기간이다. groupBy는 SIGNUP_WEEK(기본, 최근 7주)·JOB·COMPLETION,"
        + " activity는 APP_OPEN(기본)·ROUTE_START. 주 차 칸의 분모(eligible)는 그 주가 끝난 사람만 센다." + PERIOD)
    @GetMapping("/retention")
    public ApiResponse<Retention> retention(
        @RequestParam(defaultValue = "SIGNUP_WEEK") RetentionGroupBy groupBy,
        @RequestParam(defaultValue = "APP_OPEN") RetentionActivity activity,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(adminMetricService.retention(groupBy, activity, from, to));
    }

    @Operation(summary = "알림·콘텐츠 지표", description = "푸시 유형별 클릭, 알림함 클릭, 알림 권한 결과, 카테고리별 카드 담기,"
        + " 저장·스몰토크 클릭·공유·오류 노출 수. 사람 수가 아니라 이벤트 수다." + PERIOD)
    @GetMapping("/engagement")
    public ApiResponse<Engagement> engagement(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(adminMetricService.engagement(from, to));
    }
}

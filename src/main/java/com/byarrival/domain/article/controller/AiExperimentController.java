package com.byarrival.domain.article.controller;

import com.byarrival.common.response.ApiResponse;
import com.byarrival.common.time.ServiceDay;
import com.byarrival.domain.article.service.SummaryExperimentService;
import com.byarrival.domain.article.service.SummaryExperimentService.ExperimentResult;
import com.byarrival.domain.article.service.SummaryExperimentService.SeedResult;
import com.byarrival.domain.article.service.SummaryExperimentService.Variant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로컬 전용 AI 토큰 실험. 운영(prod)에는 만들어지지 않는다.
 */
@Tag(name = "Test AI Experiment", description = "로컬 전용 AI 토큰 실험")
@Profile("local")
@RestController
@RequestMapping("/api/test/ai-experiments")
@RequiredArgsConstructor
public class AiExperimentController {

    private final SummaryExperimentService experimentService;
    private final Clock clock;

    @Operation(summary = "실험용 기사 준비(AI 호출 없음)",
        description = "RSS 수집과 원문 크롤링·정제까지만 한다. 본문이 남은 기사가 요약 실험의 재료가 된다. serviceDate 기본값은 내일.")
    @PostMapping("/seed")
    public ApiResponse<SeedResult> seed(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate serviceDate) {
        return ApiResponse.ok(experimentService.seed(serviceDate == null ? ServiceDay.today(clock).plusDays(1)
            : serviceDate));
    }

    @Operation(summary = "요약 설정 비교(생각 켬/끔 등)",
        description = "같은 기사로 변형마다 배치와 같은 경로(검증·재시도)로 요약해 통과율·호출 수·토큰·예상 비용을 비교한다. "
            + "저장하지 않는다. articleIds로 기사를 고정하고 rounds로 반복할 수 있다. 변형의 serverTitle·repairNumbers를 false로 주면 그 개선 전 방식으로 돌린다. 최대 30건, 예산 기본 $0.30(최대 $1)을 넘으면 멈춘다. variants를 비우면 "
            + "현재(생각 켬)·생각 끔·수선만 생각 끔 세 가지를 돌린다. 실제 API를 호출해 비용이 든다.")
    @PostMapping("/summary")
    public ApiResponse<ExperimentResult> compareSummaries(@RequestBody SummaryExperimentRequest request) {
        return ApiResponse.ok(experimentService.compareSummaries(request.serviceDate(), request.articleIds(),
            request.limit() == null ? 20 : request.limit(), request.rounds() == null ? 1 : request.rounds(),
            request.budgetUsd(), request.variants()));
    }

    /**
     * @param serviceDate 실험할 기사의 서비스일. articleIds를 주면 쓰지 않는다
     * @param articleIds  실험할 기사를 직접 정한다. 응답의 articleIds를 넣으면 같은 기사로 다시 비교한다
     * @param limit       기사 수. 기본 20, 최대 30. articleIds를 주면 쓰지 않는다
     * @param rounds      같은 기사 묶음을 반복하는 횟수. 기본 1, 최대 5(기사 수 × 반복은 60 이하)
     * @param budgetUsd   예상 비용 상한. 기본 0.30, 최대 1.0
     * @param variants    비교할 설정. 비우면 기본 세 가지
     */
    public record SummaryExperimentRequest(
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate serviceDate,
        List<Long> articleIds,
        Integer limit,
        Integer rounds,
        Double budgetUsd,
        List<Variant> variants
    ) {
    }
}

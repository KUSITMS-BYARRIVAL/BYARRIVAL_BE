package com.byarrival.domain.article.controller;

import com.byarrival.common.response.ApiResponse;
import com.byarrival.domain.article.dto.request.ArticleSummaryThinkingExperimentRequest;
import com.byarrival.domain.article.dto.response.ArticleSummaryThinkingExperimentResponse;
import com.byarrival.domain.article.dto.response.ArticleSummaryThinkingExperimentResponse.CandidateArticle;
import com.byarrival.domain.article.service.ArticleSummaryThinkingExperimentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 요약 호출 종류별 생각 설정을 지금 배치와 같은 기사로 비교하는 로컬 실험 API (local 프로필 전용)
 */
@Tag(name = "Test", description = "로컬 확인용 테스트 API")
@Profile("local")
@Validated
@RestController
@RequestMapping("/api/test/summary-thinking-experiment")
@RequiredArgsConstructor
public class ArticleSummaryThinkingExperimentController {

    private final ArticleSummaryThinkingExperimentService experimentService;

    @Operation(summary = "실험 기사 고르기",
        description = "서비스일 추천 후보에서 카테고리를 돌아가며 ID 순으로 limit건을 고르고, 지워진 본문은 원문을 다시 가져와 메모리에 둔다. "
            + "AI를 호출하지 않는다. 서버를 다시 띄우면 본문을 다시 가져온다.")
    @GetMapping("/articles")
    public ApiResponse<List<CandidateArticle>> candidates(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate serviceDate,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
        return ApiResponse.ok(experimentService.candidates(serviceDate, limit));
    }

    @Operation(summary = "실험 실행",
        description = "BEFORE: 지금 배치(모두 생각 켬), HYBRID: 첫 호출·수선 끔·다시 쓰기 켬, REPAIR_OFF: 수선만 끔, "
            + "ALL_OFF: 모두 끔. 실제 API를 호출하며 요약은 저장하지 않는다.")
    @PostMapping("/run")
    public ApiResponse<ArticleSummaryThinkingExperimentResponse> run(
        @Valid @RequestBody ArticleSummaryThinkingExperimentRequest request) {
        return ApiResponse.ok(experimentService.run(request));
    }
}

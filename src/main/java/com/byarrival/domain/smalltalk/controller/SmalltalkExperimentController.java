package com.byarrival.domain.smalltalk.controller;

import com.byarrival.common.response.ApiResponse;
import com.byarrival.domain.smalltalk.dto.request.SmalltalkExperimentRequest;
import com.byarrival.domain.smalltalk.dto.response.SmalltalkExperimentResponse;
import com.byarrival.domain.smalltalk.dto.response.SmalltalkExperimentResponse.CandidateArticle;
import com.byarrival.domain.smalltalk.service.SmalltalkExperimentService;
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
 * 스몰토크 hook 길이 기준을 바꾸기 전과 후의 토큰을 같은 기사로 비교하는 로컬 실험 API (local 프로필 전용, 실험 후 삭제)
 */
@Tag(name = "Test", description = "로컬 확인용 테스트 API")
@Profile("local")
@Validated
@RestController
@RequestMapping("/api/test/smalltalk-experiment")
@RequiredArgsConstructor
public class SmalltalkExperimentController {

    private final SmalltalkExperimentService experimentService;

    @Operation(summary = "실험 기사 고르기",
        description = "서비스일 추천 후보 기사에서 카테고리를 돌아가며 인기순으로 limit건을 고른다. AI를 호출하지 않는다.")
    @GetMapping("/articles")
    public ApiResponse<List<CandidateArticle>> candidates(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate serviceDate,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
        return ApiResponse.ok(experimentService.candidates(serviceDate, limit));
    }

    @Operation(summary = "실험 실행",
        description = "BEFORE는 hook 30자 초과, AFTER는 40자 초과일 때 다시 요청한다. 실제 API를 호출하며 스몰토크는 저장하지 않는다.")
    @PostMapping("/run")
    public ApiResponse<SmalltalkExperimentResponse> run(@Valid @RequestBody SmalltalkExperimentRequest request) {
        return ApiResponse.ok(experimentService.run(request));
    }
}

package com.byarrival.domain.smalltalk.dto.response;

import com.byarrival.domain.ai.service.ClaudeClient.TokenUsage;
import com.byarrival.domain.smalltalk.dto.request.SmalltalkExperimentRequest.Variant;
import java.util.List;

/**
 * 로컬 토큰 실험 결과
 *
 * @param maxHookLength    이 길이를 넘는 hook만 다시 요청했다
 * @param succeeded        검증을 통과한 기사 수
 * @param failed           재요청을 다 써도 통과하지 못한 기사 수
 * @param unsuitable       AI가 대화 소재로 알맞지 않다고 본 기사 수(다시 요청하지 않는다)
 * @param skipped          요약이 없어 실험하지 않은 기사 ID
 * @param calls            전체 호출 수
 * @param retries          첫 호출을 뺀 다시 요청 수
 * @param lengthRetries    hook 길이 때문에 실패한 시도 수
 * @param overRecommended  권장 30자를 넘긴 채 통과한 hook 수
 * @param tokens           쓴 토큰. inputTokens는 캐시를 쓰지 않은 입력만 센다
 * @param totalInputTokens 캐시 읽기·쓰기를 더한 전체 입력 토큰. 실행 순서에 따른 캐시 차이 없이 비교할 때 쓴다
 * @param tokenSummary     배치 알림과 같은 형식의 토큰 표기
 * @param estimatedCostUsd 예상 비용(USD)
 */
public record SmalltalkExperimentResponse(
    Variant variant,
    int maxHookLength,
    int articleCount,
    int succeeded,
    int failed,
    int unsuitable,
    List<Long> skipped,
    long calls,
    long retries,
    long lengthRetries,
    int overRecommended,
    TokenUsage tokens,
    long totalInputTokens,
    String tokenSummary,
    double estimatedCostUsd,
    List<ArticleResult> articles
) {

    /**
     * @param status     SUCCEEDED, FAILED, UNSUITABLE
     * @param hookLength 통과한 hook의 글자 수. 통과하지 못했으면 0
     * @param failures   시도마다 실패한 단계와 사유
     */
    public record ArticleResult(Long articleId, String categoryName, String title, String status, String hook,
                                int hookLength, long calls, TokenUsage tokens, List<String> failures) {
    }

    public record CandidateArticle(Long articleId, String categoryName, String title) {
    }
}

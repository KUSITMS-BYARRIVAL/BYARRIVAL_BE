package com.byarrival.domain.article.dto.response;

import com.byarrival.domain.ai.service.ClaudeClient.TokenUsage;
import com.byarrival.domain.article.dto.request.ArticleSummaryThinkingExperimentRequest.Variant;
import com.byarrival.domain.article.entity.ArticleDifficulty;
import java.util.List;
import java.util.Map;

/**
 * 로컬 토큰 실험(요약 호출 종류별 생각 설정) 결과
 *
 * @param thinking               호출 종류별 생각 설정. full: 첫 호출, repair: 본문 없이 고치기, regenerate: 본문과 함께 다시 쓰기
 * @param failedArticleIds       최대 횟수까지 검증을 통과하지 못한 기사. 배치라면 추천에서 빠진다
 * @param skipped                본문을 준비하지 못해 실험하지 않은 기사 ID
 * @param callsByMode            호출 종류별 호출 수
 * @param outputTokensByMode     호출 종류별 출력 토큰 합(생각 토큰 포함)
 * @param avgOutputTokensByMode  호출 종류별 호출 1회당 평균 출력 토큰
 * @param retries                첫 호출을 뺀 다시 요청 수
 * @param callFailures           응답을 쓰지 못한 호출 수(max_tokens로 잘림, API 오류 등)
 * @param validationFailures     검증에 실패한 시도 수
 * @param needsArticleFailures   근거·숫자처럼 본문을 다시 봐야 하는 위반이 들어 있던 시도 수
 * @param avgOutputTokensPerCall 호출 1회당 평균 출력 토큰
 * @param estimatedCostUsd       이번 실행의 실제 예상 비용(캐시 쓰기 포함)
 * @param warmCacheCostUsd       캐시 쓰기를 캐시 읽기로 바꿔 계산한 비용. 캐시가 데워진 배치와 같은 조건이라 변형끼리 이 값으로 비교한다
 * @param costPerSucceededUsd    성공한 기사 1건당 warmCacheCostUsd
 */
public record ArticleSummaryThinkingExperimentResponse(
    Variant variant,
    Map<String, String> thinking,
    int articleCount,
    int succeeded,
    int failed,
    List<Long> failedArticleIds,
    List<Long> skipped,
    long calls,
    Map<String, Long> callsByMode,
    Map<String, Long> outputTokensByMode,
    Map<String, Double> avgOutputTokensByMode,
    long retries,
    long callFailures,
    long validationFailures,
    long needsArticleFailures,
    TokenUsage tokens,
    double avgOutputTokensPerCall,
    String tokenSummary,
    double estimatedCostUsd,
    double warmCacheCostUsd,
    double costPerSucceededUsd,
    List<ArticleResult> articles
) {

    /**
     * @param status   SUCCEEDED, FAILED
     * @param attempts 시도마다 호출 종류, 출력 토큰, 결과(통과·실패 사유)
     */
    public record ArticleResult(Long articleId, String title, ArticleDifficulty difficulty, String status,
                                String oneLine, List<String> sentences, long calls, TokenUsage tokens,
                                List<String> attempts) {
    }

    /**
     * @param contentLength 준비한 본문 글자 수. 0이면 본문을 가져오지 못해 실험할 수 없다
     * @param contentSource DB(남아 있던 본문), CRAWLED(원문을 다시 가져옴), FAILED
     */
    public record CandidateArticle(Long articleId, String categoryName, String title, ArticleDifficulty difficulty,
                                   int contentLength, String contentSource) {
    }
}

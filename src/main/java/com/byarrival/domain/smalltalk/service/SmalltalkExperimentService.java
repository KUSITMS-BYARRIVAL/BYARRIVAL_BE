package com.byarrival.domain.smalltalk.service;

import com.byarrival.domain.ai.config.AnthropicProperties;
import com.byarrival.domain.ai.service.ClaudeClient.TokenUsage;
import com.byarrival.domain.article.entity.Article;
import com.byarrival.domain.article.service.ArticleQueryService;
import com.byarrival.domain.category.service.CategoryMappingService;
import com.byarrival.domain.smalltalk.dto.request.SmalltalkExperimentRequest;
import com.byarrival.domain.smalltalk.dto.request.SmalltalkExperimentRequest.Variant;
import com.byarrival.domain.smalltalk.dto.response.SmalltalkExperimentResponse;
import com.byarrival.domain.smalltalk.dto.response.SmalltalkExperimentResponse.ArticleResult;
import com.byarrival.domain.smalltalk.dto.response.SmalltalkExperimentResponse.CandidateArticle;
import com.byarrival.domain.smalltalk.service.SmalltalkGenerationService.HookTrial;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 로컬 토큰 실험: hook 길이 재요청 기준(30자 → 40자)을 바꾸기 전과 후를 같은 기사로 비교한다(local 프로필 전용).
 * 배치와 같은 재요청 규칙으로 실제 API를 호출하지만 스몰토크는 저장하지 않는다. 실험이 끝나면 지운다.
 */
@Slf4j
@Profile("local")
@Service
@RequiredArgsConstructor
public class SmalltalkExperimentService {

    static final int BEFORE_MAX_HOOK_LENGTH = 30;
    private static final Pattern LENGTH_PROBLEM = Pattern.compile("hook이 \\d+자입니다");

    private final ArticleQueryService articleQueryService;
    private final CategoryMappingService categoryMappingService;
    private final SmalltalkGenerationService generationService;
    private final AnthropicProperties anthropicProperties;

    /**
     * 서비스일 추천 후보 기사에서 카테고리를 돌아가며 인기순으로 limit건을 고른다. 두 실행에 같은 기사를 쓰려고 ID를 먼저 뽑는다.
     */
    public List<CandidateArticle> candidates(LocalDate serviceDate, int limit) {
        Map<Long, String> categoryNames = categoryMappingService.getActiveCategoryNames();
        Map<Long, Deque<Article>> byCategory = new LinkedHashMap<>();
        articleQueryService.findRecommendableAll(serviceDate).stream()
            .sorted(Comparator.comparing(Article::getId))
            .forEach(article -> byCategory.computeIfAbsent(article.getCategoryId(), id -> new ArrayDeque<>())
                .add(article));
        List<CandidateArticle> picked = new ArrayList<>();
        while (picked.size() < limit && byCategory.values().stream().anyMatch(queue -> !queue.isEmpty())) {
            for (Deque<Article> queue : byCategory.values()) {
                if (picked.size() >= limit || queue.isEmpty()) {
                    continue;
                }
                Article article = queue.poll();
                picked.add(new CandidateArticle(article.getId(),
                    categoryNames.getOrDefault(article.getCategoryId(), ""), article.getTitle()));
            }
        }
        return picked;
    }

    /**
     * 요청한 순서대로 한 건씩 실행한다. 같은 시스템 프롬프트라 첫 호출 뒤에는 캐시를 읽는다.
     */
    public SmalltalkExperimentResponse run(SmalltalkExperimentRequest request) {
        int maxHookLength = request.variant() == Variant.BEFORE
            ? BEFORE_MAX_HOOK_LENGTH : SmalltalkValidator.MAX_HOOK_LENGTH;
        Map<Long, String> categoryNames = categoryMappingService.getActiveCategoryNames();
        Map<Long, Article> articles = articleQueryService.findAllByIds(request.articleIds());

        List<ArticleResult> results = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        for (Long articleId : request.articleIds().stream().distinct().toList()) {
            Article article = articles.get(articleId);
            if (article == null || article.getSummaryOneLine() == null) {
                skipped.add(articleId);
                continue;
            }
            String categoryName = categoryNames.getOrDefault(article.getCategoryId(), "");
            HookTrial trial = generationService.trial(article, categoryName, maxHookLength);
            results.add(new ArticleResult(articleId, categoryName, article.getTitle(), status(trial), trial.hook(),
                trial.hook() == null ? 0 : trial.hook().codePointCount(0, trial.hook().length()), trial.calls(),
                trial.tokens(), trial.failures()));
        }

        TokenUsage tokens = results.stream().map(ArticleResult::tokens).reduce(TokenUsage.ZERO, TokenUsage::plus);
        long calls = results.stream().mapToLong(ArticleResult::calls).sum();
        long retries = results.stream().mapToLong(result -> Math.max(0, result.calls() - 1)).sum();
        long lengthRetries = results.stream().flatMap(result -> result.failures().stream())
            .filter(failure -> LENGTH_PROBLEM.matcher(failure).find())
            .count();
        int overRecommended = (int) results.stream()
            .filter(result -> result.hookLength() > SmalltalkValidator.RECOMMENDED_HOOK_LENGTH)
            .count();
        SmalltalkExperimentResponse response = new SmalltalkExperimentResponse(request.variant(), maxHookLength,
            results.size(), count(results, "SUCCEEDED"), count(results, "FAILED"), count(results, "UNSUITABLE"),
            List.copyOf(skipped), calls, retries, lengthRetries, overRecommended, tokens,
            tokens.inputTokens() + tokens.cacheWriteTokens() + tokens.cacheReadTokens(), tokens.describe(),
            anthropicProperties.estimateCost(tokens), List.copyOf(results));
        log.info("[스몰토크 토큰 실험] variant={} 기사 {}건, 성공 {}, 실패 {}, 알맞지 않음 {}, 호출 {}회(다시 요청 {}회, 길이 {}회), 토큰 {}",
            request.variant(), response.articleCount(), response.succeeded(), response.failed(), response.unsuitable(),
            calls, retries, lengthRetries, response.tokenSummary());
        return response;
    }

    private static String status(HookTrial trial) {
        if (trial.hook() != null) {
            return "SUCCEEDED";
        }
        return trial.unsuitable() ? "UNSUITABLE" : "FAILED";
    }

    private static int count(List<ArticleResult> results, String status) {
        return (int) results.stream().filter(result -> status.equals(result.status())).count();
    }
}

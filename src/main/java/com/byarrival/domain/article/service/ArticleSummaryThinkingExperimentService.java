package com.byarrival.domain.article.service;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.domain.ai.config.AnthropicProperties;
import com.byarrival.domain.ai.exception.AiRateLimitedException;
import com.byarrival.domain.ai.exception.AiResponseInvalidException;
import com.byarrival.domain.ai.service.ClaudeClient;
import com.byarrival.domain.ai.service.ClaudeClient.ClaudeResult;
import com.byarrival.domain.ai.service.ClaudeClient.TokenUsage;
import com.byarrival.domain.article.config.ArticleSummaryProperties;
import com.byarrival.domain.article.dto.ArticleSummaryOutput;
import com.byarrival.domain.article.dto.request.ArticleSummaryThinkingExperimentRequest;
import com.byarrival.domain.article.dto.request.ArticleSummaryThinkingExperimentRequest.Variant;
import com.byarrival.domain.article.dto.response.ArticleSummaryThinkingExperimentResponse;
import com.byarrival.domain.article.dto.response.ArticleSummaryThinkingExperimentResponse.ArticleResult;
import com.byarrival.domain.article.dto.response.ArticleSummaryThinkingExperimentResponse.CandidateArticle;
import com.byarrival.domain.article.entity.Article;
import com.byarrival.domain.article.entity.ArticleDifficulty;
import com.byarrival.domain.article.exception.ArticleSummaryInvalidException;
import com.byarrival.domain.article.service.ArticleCrawler.CrawlResult;
import com.byarrival.domain.article.service.ArticleSummaryStore.RegenerationSource;
import com.byarrival.domain.article.service.ArticleSummaryValidator.ValidatedSummary;
import com.byarrival.domain.category.service.CategoryMappingService;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 로컬 토큰 실험: 요약 호출 종류(첫 호출·수선·다시 쓰기)별 생각 설정을 바꿔 지금 배치와 같은 기사로 비교한다(local 프로필 전용).
 * 변형마다 생각 설정만 바꾼 {@link ArticleSummaryGenerator}를 만들어 배치와 같은 메시지·생각 깊이로 호출하고,
 * 재요청 규칙은 ArticleSummaryService.generateValid와 같다. 요약을 마친 기사는 본문을 지우므로 기사 고르기에서
 * 원문을 다시 가져와 메모리에 둔다. 요약은 저장하지 않는다.
 */
@Slf4j
@Profile("local")
@Service
public class ArticleSummaryThinkingExperimentService {

    // 배치(요약 동시 실행 8)보다 적게 돌려 로컬에서 요청 한도에 덜 걸리게 한다
    private static final int CONCURRENCY = 4;
    private static final List<String> MODES = List.of("full", "repair", "regenerate");

    private final ArticleQueryService articleQueryService;
    private final ArticleSummaryStore store;
    private final ArticleCrawler crawler;
    private final CategoryMappingService categoryMappingService;
    private final ArticleSummaryValidator validator;
    private final ArticleSummaryProperties properties;
    private final AnthropicProperties anthropicProperties;
    private final Map<Variant, ArticleSummaryGenerator> generators = new EnumMap<>(Variant.class);
    // 모든 변형이 같은 본문을 쓰도록 기사 고르기에서 가져온 본문을 보관한다
    private final Map<Long, Prepared> prepared = new ConcurrentHashMap<>();

    public ArticleSummaryThinkingExperimentService(ArticleQueryService articleQueryService, ArticleSummaryStore store,
        ArticleCrawler crawler, CategoryMappingService categoryMappingService, ArticleSummaryValidator validator,
        ClaudeClient claudeClient, ArticleSummaryProperties properties, AnthropicProperties anthropicProperties) {
        this.articleQueryService = articleQueryService;
        this.store = store;
        this.crawler = crawler;
        this.categoryMappingService = categoryMappingService;
        this.validator = validator;
        this.properties = properties;
        this.anthropicProperties = anthropicProperties;
        for (Variant variant : Variant.values()) {
            generators.put(variant, new ArticleSummaryGenerator(claudeClient,
                properties.withThinking(variant.first(), variant.repair(), variant.regenerate())));
        }
    }

    /**
     * 서비스일 추천 후보에서 카테고리를 돌아가며 ID 순으로 limit건을 고르고 본문을 준비한다. AI를 호출하지 않는다.
     */
    public List<CandidateArticle> candidates(LocalDate serviceDate, int limit) {
        Map<Long, String> categoryNames = categoryMappingService.getActiveCategoryNames();
        Map<Long, Deque<Article>> byCategory = new LinkedHashMap<>();
        articleQueryService.findRecommendableAll(serviceDate).stream()
            .sorted(Comparator.comparing(Article::getId))
            .forEach(article -> byCategory.computeIfAbsent(article.getCategoryId(), id -> new ArrayDeque<>())
                .add(article));
        List<Article> picked = new ArrayList<>();
        while (picked.size() < limit && byCategory.values().stream().anyMatch(queue -> !queue.isEmpty())) {
            for (Deque<Article> queue : byCategory.values()) {
                if (picked.size() < limit && !queue.isEmpty()) {
                    picked.add(queue.poll());
                }
            }
        }
        return picked.stream().map(article -> {
            Prepared ready = prepare(article.getId());
            return new CandidateArticle(article.getId(), categoryNames.getOrDefault(article.getCategoryId(), ""),
                article.getTitle(), ready == null ? article.getDifficulty() : ready.difficulty(),
                ready == null ? 0 : ready.content().length(), ready == null ? "FAILED" : ready.source());
        }).toList();
    }

    public ArticleSummaryThinkingExperimentResponse run(ArticleSummaryThinkingExperimentRequest request) {
        Variant variant = request.variant();
        ArticleSummaryGenerator generator = generators.get(variant);

        List<Long> skipped = new ArrayList<>();
        List<Prepared> inputs = new ArrayList<>();
        for (Long articleId : request.articleIds().stream().distinct().toList()) {
            Prepared ready = prepare(articleId);
            if (ready == null) {
                skipped.add(articleId);
            } else {
                inputs.add(ready);
            }
        }

        Counter counter = new Counter();
        List<ArticleResult> results;
        try (ExecutorService executor = Executors.newFixedThreadPool(CONCURRENCY)) {
            List<CompletableFuture<ArticleResult>> futures = inputs.stream()
                .map(input -> CompletableFuture.supplyAsync(() -> trial(input, generator, counter), executor))
                .toList();
            results = futures.stream().map(CompletableFuture::join).toList();
        }

        TokenUsage tokens = results.stream().map(ArticleResult::tokens).reduce(TokenUsage.ZERO, TokenUsage::plus);
        long calls = results.stream().mapToLong(ArticleResult::calls).sum();
        List<Long> failedIds = results.stream().filter(result -> "FAILED".equals(result.status()))
            .map(ArticleResult::articleId).toList();
        int succeeded = results.size() - failedIds.size();
        double warmCost = anthropicProperties.estimateCost(new TokenUsage(tokens.inputTokens(),
            tokens.outputTokens(), 0, tokens.cacheReadTokens() + tokens.cacheWriteTokens()));

        ArticleSummaryThinkingExperimentResponse response = new ArticleSummaryThinkingExperimentResponse(variant,
            thinkingOf(variant), results.size(), succeeded, failedIds.size(), failedIds, List.copyOf(skipped), calls,
            counter.callsByMode(), counter.outputByMode(), counter.avgOutputByMode(), counter.get("retries"),
            counter.get("callFailures"), counter.get("validationFailures"), counter.get("needsArticleFailures"),
            tokens, average(tokens.outputTokens(), calls), tokens.describe(), anthropicProperties.estimateCost(tokens),
            round(warmCost), succeeded == 0 ? 0 : round(warmCost / succeeded), results);
        log.info("[요약 생각 실험] variant={} 기사 {}건, 성공 {}, 실패 {}, 호출 {}회 {}, 호출당 출력 {}, 토큰 {}, ${} (데워진 캐시 기준 ${})",
            variant, response.articleCount(), succeeded, failedIds.size(), calls, counter.callsByMode(),
            response.avgOutputTokensPerCall(), response.tokenSummary(), response.estimatedCostUsd(),
            response.warmCacheCostUsd());
        return response;
    }

    // ArticleSummaryService.generateValid와 같은 재요청 규칙으로 기사 1건을 요약한다
    private ArticleResult trial(Prepared input, ArticleSummaryGenerator generator, Counter counter) {
        TokenUsage tokens = TokenUsage.ZERO;
        long calls = 0;
        List<String> attempts = new ArrayList<>();
        ArticleSummaryOutput previous = null;
        String problems = null;
        boolean repair = false;
        int maxAttempts = properties.maxRetries() + 1;
        int rateLimited = 0;
        int failedRepairsInRow = 0;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            String mode = previous == null ? "full" : repair ? "repair" : "regenerate";
            ArticleSummaryOutput output;
            TokenUsage usage;
            try {
                ClaudeResult<ArticleSummaryOutput> result = switch (mode) {
                    case "full" -> generator.generate(input.title(), input.content(), input.difficulty());
                    case "repair" -> generator.repair(input.title(), input.difficulty(), previous, problems);
                    default -> generator.regenerate(input.title(), input.content(), input.difficulty(), previous,
                        problems);
                };
                usage = result.usage();
                output = result.output();
            } catch (AiRateLimitedException e) {
                attempts.add(attempt + " " + mode + " 요청 한도 초과");
                if (rateLimited < ArticleSummaryService.MAX_RATE_LIMITED_RETRIES) {
                    rateLimited++;
                    attempt--;
                }
                continue;
            } catch (BusinessException e) {
                TokenUsage failedUsage = AiResponseInvalidException.usageOf(e);
                tokens = tokens.plus(failedUsage);
                calls++;
                counter.call(mode, failedUsage, calls > 1);
                counter.add("callFailures");
                attempts.add(attempt + " " + mode + " 출력 " + failedUsage.outputTokens() + " 호출 실패: "
                    + oneLine(e.getMessage()));
                if (!"repair".equals(mode)) {
                    previous = null;
                    problems = null;
                }
                continue;
            }
            tokens = tokens.plus(usage);
            calls++;
            counter.call(mode, usage, calls > 1);
            try {
                ValidatedSummary summary = validator.validate(output, input.title(), input.content(),
                    input.difficulty());
                attempts.add(attempt + " " + mode + " 출력 " + usage.outputTokens() + " 통과");
                return result(input, "SUCCEEDED", summary, calls, tokens, attempts);
            } catch (ArticleSummaryInvalidException e) {
                counter.add("validationFailures");
                if (e.isNeedsArticle()) {
                    counter.add("needsArticleFailures");
                }
                attempts.add(attempt + " " + mode + " 출력 " + usage.outputTokens() + " 검증 실패: "
                    + oneLine(e.getMessage()));
                boolean repaired = "repair".equals(mode);
                failedRepairsInRow = repaired ? failedRepairsInRow + 1 : 0;
                boolean stuck = repaired && (output.equals(previous)
                    || failedRepairsInRow >= ArticleSummaryService.MAX_REPAIRS_IN_ROW);
                previous = output;
                problems = e.getMessage();
                repair = !e.isNeedsArticle() && !stuck;
                if (!repair) {
                    failedRepairsInRow = 0;
                }
            }
        }
        return result(input, "FAILED", null, calls, tokens, attempts);
    }

    private static Map<String, String> thinkingOf(Variant variant) {
        Map<String, String> thinking = new LinkedHashMap<>();
        thinking.put("full", variant.first().name());
        thinking.put("repair", variant.repair().name());
        thinking.put("regenerate", variant.regenerate().name());
        return thinking;
    }

    private static ArticleResult result(Prepared input, String status, ValidatedSummary summary, long calls,
        TokenUsage tokens, List<String> attempts) {
        return new ArticleResult(input.articleId(), input.title(), input.difficulty(), status,
            summary == null ? null : summary.oneLine(), summary == null ? List.of() : summary.sentences(), calls,
            tokens, List.copyOf(attempts));
    }

    // 남아 있는 본문이 있으면 쓰고, 없으면 원문을 다시 가져온다. 한 번 준비한 본문은 실험 내내 그대로 쓴다
    private Prepared prepare(Long articleId) {
        Prepared cached = prepared.get(articleId);
        if (cached != null) {
            return cached;
        }
        RegenerationSource source = store.loadForRegeneration(articleId).orElse(null);
        if (source == null) {
            return null;
        }
        String content = source.content();
        String from = "DB";
        if (content == null) {
            CrawlResult crawled = crawler.crawl(source.link());
            if (crawled.article() == null) {
                log.info("[요약 생각 실험] articleId={} 원문을 다시 가져오지 못함", articleId);
                return null;
            }
            content = crawled.article().cleanedContent();
            from = "CRAWLED";
        }
        ArticleDifficulty difficulty = source.difficulty() != null ? source.difficulty() : ArticleDifficulty.EASY;
        Prepared ready = new Prepared(articleId, source.title(), content, difficulty, from);
        prepared.put(articleId, ready);
        return ready;
    }

    private static double average(long total, long count) {
        return count == 0 ? 0 : Math.round(total * 10.0 / count) / 10.0;
    }

    private static double round(double usd) {
        return Math.round(usd * 100_000_000.0) / 100_000_000.0;
    }

    private static String oneLine(String message) {
        return message == null ? "" : message.replaceAll("\\R", " | ");
    }

    private record Prepared(Long articleId, String title, String content, ArticleDifficulty difficulty,
                            String source) {
    }

    // 여러 기사를 동시에 돌리므로 동시 접근에 안전한 맵으로 센다
    private static final class Counter {

        private final Map<String, Long> counts = new ConcurrentHashMap<>();
        private final Map<String, Long> calls = new ConcurrentHashMap<>();
        private final Map<String, Long> output = new ConcurrentHashMap<>();

        void add(String key) {
            counts.merge(key, 1L, Long::sum);
        }

        long get(String key) {
            return counts.getOrDefault(key, 0L);
        }

        void call(String mode, TokenUsage usage, boolean retry) {
            calls.merge(mode, 1L, Long::sum);
            output.merge(mode, usage.outputTokens(), Long::sum);
            if (retry) {
                add("retries");
            }
        }

        Map<String, Long> callsByMode() {
            return ordered(calls);
        }

        Map<String, Long> outputByMode() {
            return ordered(output);
        }

        Map<String, Double> avgOutputByMode() {
            Map<String, Double> averages = new LinkedHashMap<>();
            MODES.forEach(mode -> averages.put(mode,
                average(output.getOrDefault(mode, 0L), calls.getOrDefault(mode, 0L))));
            return averages;
        }

        private static Map<String, Long> ordered(Map<String, Long> values) {
            Map<String, Long> ordered = new LinkedHashMap<>();
            Stream.of("full", "repair", "regenerate").forEach(mode -> ordered.put(mode, values.getOrDefault(mode, 0L)));
            return ordered;
        }
    }
}

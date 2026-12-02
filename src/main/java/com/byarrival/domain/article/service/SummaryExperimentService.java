package com.byarrival.domain.article.service;

import com.byarrival.common.exception.BusinessException;
import com.byarrival.common.exception.CommonErrorCode;
import com.byarrival.domain.ai.config.AnthropicProperties;
import com.byarrival.domain.ai.service.ClaudeClient;
import com.byarrival.domain.ai.service.ClaudeClient.TokenUsage;
import com.byarrival.domain.ai.service.ClaudeThinking;
import com.byarrival.domain.article.config.ArticleSummaryProperties;
import com.byarrival.domain.article.entity.Article;
import com.byarrival.domain.article.entity.ArticleDifficulty;
import com.byarrival.domain.article.repository.ArticleRepository;
import com.byarrival.domain.article.service.ArticleCrawler.CrawlResult;
import com.byarrival.domain.article.service.ArticleSummaryService.SummaryTrial;
import com.byarrival.domain.article.service.ArticleSummaryStore.RegenerationSource;
import com.byarrival.domain.article.service.ArticleSummaryStore.SummaryInput;
import com.byarrival.domain.feed.dto.FeedCollectResult;
import com.byarrival.domain.feed.dto.FetchedFeed;
import com.byarrival.domain.feed.service.FeedCollectService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 로컬 전용 AI 요약 실험. 같은 기사로 설정(생각·effort)만 바꿔 요약해 토큰과 검증 통과율을 비교한다.
 * <ul>
 *     <li>배치와 같은 경로(검증·재시도)로 요약하고, 결과는 저장하지 않는다.</li>
 *     <li>변형 하나를 모든 기사에 끝낸 뒤 다음 변형을 돌린다. 생각 설정이 바뀌면 캐시 조건이 달라지기 때문이다.</li>
 *     <li>예상 비용이 예산을 넘으면 그 자리에서 멈추고 그때까지의 결과만 돌려준다.</li>
 * </ul>
 * 실제 Claude API를 호출하므로 로컬에 넣은 API 키로 비용이 든다.
 */
@Slf4j
@Service
@Profile("local")
public class SummaryExperimentService {

    static final int MAX_ARTICLES = 30;
    static final double MAX_BUDGET_USD = 1.0;
    static final double DEFAULT_BUDGET_USD = 0.30;
    // 예산을 넘었는지 이만큼씩 동시에 요약할 때마다 확인한다
    static final int CHUNK_SIZE = 4;
    static final Set<String> EFFORTS = Set.of("low", "medium", "high");

    private final FeedCollectService feedCollectService;
    private final ArticleCollectService articleCollectService;
    private final ArticleRepository articleRepository;
    private final ArticleSummaryStore summaryStore;
    private final ArticleSummaryValidator validator;
    private final ArticleCrawler crawler;
    private final ClaudeClient claudeClient;
    private final ArticleSummaryProperties baseProperties;
    private final AnthropicProperties anthropicProperties;
    private final ExecutorService executor;

    public SummaryExperimentService(FeedCollectService feedCollectService,
        ArticleCollectService articleCollectService, ArticleRepository articleRepository,
        ArticleSummaryStore summaryStore, ArticleSummaryValidator validator, ArticleCrawler crawler,
        ClaudeClient claudeClient, ArticleSummaryProperties baseProperties, AnthropicProperties anthropicProperties,
        @Qualifier("articleSummaryExecutor") ExecutorService executor) {
        this.feedCollectService = feedCollectService;
        this.articleCollectService = articleCollectService;
        this.articleRepository = articleRepository;
        this.summaryStore = summaryStore;
        this.validator = validator;
        this.crawler = crawler;
        this.claudeClient = claudeClient;
        this.baseProperties = baseProperties;
        this.anthropicProperties = anthropicProperties;
        this.executor = executor;
    }

    /**
     * 실험할 기사를 준비한다. RSS 수집과 원문 크롤링·정제까지만 하고 AI는 부르지 않는다.
     * 저장한 기사는 본문이 남아 있어(CLEANED) 요약 실험의 재료가 된다.
     */
    public SeedResult seed(LocalDate serviceDate) {
        FeedCollectResult collected = feedCollectService.collect(serviceDate);
        int saved = 0;
        List<Long> saveFailedFeedIds = new ArrayList<>();
        for (FetchedFeed feed : collected.fetchedFeeds()) {
            try {
                saved += articleCollectService.collect(feed, serviceDate);
            } catch (RuntimeException e) {
                saveFailedFeedIds.add(feed.feedId());
                log.warn("[AI 실험] feedId={} 기사 저장 실패 - {}", feed.feedId(), e.getMessage());
            }
        }
        int withContent = summaryStore.loadPending(serviceDate).size();
        return new SeedResult(serviceDate, collected.fetchedFeeds().size(), collected.failedFeedIds(), saved,
            saveFailedFeedIds, withContent);
    }

    public ExperimentResult compareSummaries(LocalDate serviceDate, int limit, Double budgetUsd,
        List<Variant> variants) {
        if (serviceDate == null) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT_VALUE, "serviceDate가 필요합니다.");
        }
        if (limit < 1 || limit > MAX_ARTICLES) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT_VALUE, "기사 수는 1~" + MAX_ARTICLES + "건입니다.");
        }
        double budget = budgetUsd == null ? DEFAULT_BUDGET_USD : budgetUsd;
        if (budget <= 0 || budget > MAX_BUDGET_USD) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT_VALUE, "예산은 0 초과 $" + MAX_BUDGET_USD + " 이하입니다.");
        }
        List<Variant> plan = variants == null || variants.isEmpty() ? defaultVariants() : variants;
        plan.forEach(SummaryExperimentService::validate);

        Samples samples = loadSamples(serviceDate, limit);
        if (samples.inputs().isEmpty()) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND,
                "실험할 기사가 없습니다. 먼저 /api/test/ai-experiments/seed로 기사를 모으세요.");
        }

        double spent = 0;
        boolean stopped = false;
        List<VariantResult> results = new ArrayList<>();
        for (Variant variant : plan) {
            if (stopped) {
                break;
            }
            ArticleSummaryService service = serviceFor(variant);
            List<ArticleTrial> trials = new ArrayList<>();
            List<Sample> inputs = samples.inputs();
            for (int from = 0; from < inputs.size(); from += CHUNK_SIZE) {
                if (spent >= budget) {
                    stopped = true;
                    break;
                }
                List<CompletableFuture<ArticleTrial>> futures = inputs.subList(from,
                        Math.min(from + CHUNK_SIZE, inputs.size())).stream()
                    .map(sample -> CompletableFuture.supplyAsync(() -> run(service, sample), executor))
                    .toList();
                for (CompletableFuture<ArticleTrial> future : futures) {
                    ArticleTrial trial = future.join();
                    trials.add(trial);
                    spent += cost(trial.tokens());
                }
            }
            results.add(summarize(variant, trials));
            log.info("[AI 실험] 변형={} 기사 {}건 · 누적 예상 비용 ${}", variant.name(), trials.size(),
                String.format("%.4f", spent));
        }
        return new ExperimentResult(serviceDate, samples.inputs().size(), samples.skipped(), budget,
            Math.round(spent * 10000) / 10000.0, stopped, results);
    }

    static List<Variant> defaultVariants() {
        return List.of(
            new Variant("현재(생각 켬)", "adaptive", "adaptive", null, null, null),
            new Variant("생각 끔", "disabled", "disabled", null, null, null),
            new Variant("수선만 생각 끔", "adaptive", "disabled", null, null, null));
    }

    private static void validate(Variant variant) {
        if (variant.name() == null || variant.name().isBlank()) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT_VALUE, "변형 이름이 필요합니다.");
        }
        for (String effort : new String[]{variant.effort(), variant.regenerateEffort(), variant.repairEffort()}) {
            if (effort != null && !EFFORTS.contains(effort.toLowerCase())) {
                // Haiku 5.5는 effort high 이하에서만 생각을 끌 수 있어 실험도 그 범위만 받는다
                throw new BusinessException(CommonErrorCode.INVALID_INPUT_VALUE, "effort는 low·medium·high만 씁니다.");
            }
        }
        try {
            ClaudeThinking.from(variant.thinking());
            ClaudeThinking.from(variant.repairThinking());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT_VALUE, "thinking은 adaptive·disabled만 씁니다.");
        }
    }

    private ArticleSummaryService serviceFor(Variant variant) {
        ArticleSummaryProperties properties = new ArticleSummaryProperties(baseProperties.model(),
            baseProperties.maxTokens(), or(variant.effort(), baseProperties.effort()),
            or(variant.regenerateEffort(), baseProperties.regenerateEffort()),
            or(variant.repairEffort(), baseProperties.repairEffort()), baseProperties.concurrency(),
            baseProperties.maxRetries(), or(variant.thinking(), baseProperties.thinking()),
            or(variant.repairThinking(), baseProperties.repairThinking()));
        return new ArticleSummaryService(new ArticleSummaryGenerator(claudeClient, properties), validator,
            summaryStore, executor, properties);
    }

    private ArticleTrial run(ArticleSummaryService service, Sample sample) {
        try {
            SummaryTrial trial = service.trial(sample.input(), sample.difficulty());
            return new ArticleTrial(sample.input().articleId(), sample.input().title(), trial.summary() != null,
                trial.usage().calls(), trial.usage().tokens(),
                trial.summary() == null ? List.of() : trial.summary().sentences(), trial.problems());
        } catch (RuntimeException e) {
            log.warn("[AI 실험] articleId={} 실패 - {}", sample.input().articleId(), e.getClass().getSimpleName());
            return new ArticleTrial(sample.input().articleId(), sample.input().title(), false, 0, TokenUsage.ZERO,
                List.of(), List.of("오류: " + e.getClass().getSimpleName()));
        }
    }

    // 본문이 남은 기사(요약 전)를 먼저 쓰고, 모자라면 요약을 마친 기사의 원문을 다시 가져온다
    private Samples loadSamples(LocalDate serviceDate, int limit) {
        List<Article> articles = new ArrayList<>(articleRepository.findAllByServiceDateAndCategoryIdIsNotNull(
            serviceDate));
        articles.sort(Comparator.comparing(Article::getId));
        List<Sample> withContent = new ArrayList<>();
        List<RegenerationSource> withoutContent = new ArrayList<>();
        for (Article article : articles) {
            summaryStore.loadForRegeneration(article.getId()).ifPresent(source -> {
                if (source.content() != null) {
                    withContent.add(sampleOf(source, source.content()));
                } else {
                    withoutContent.add(source);
                }
            });
        }
        List<Sample> samples = new ArrayList<>(withContent.subList(0, Math.min(limit, withContent.size())));
        List<Long> skipped = new ArrayList<>();
        for (RegenerationSource source : withoutContent) {
            if (samples.size() >= limit) {
                break;
            }
            CrawlResult crawled = crawler.crawl(source.link());
            if (crawled.article() == null) {
                skipped.add(source.articleId());
                continue;
            }
            samples.add(sampleOf(source, crawled.article().cleanedContent()));
        }
        return new Samples(samples, skipped);
    }

    private static Sample sampleOf(RegenerationSource source, String content) {
        ArticleDifficulty difficulty = source.difficulty() == null ? ArticleDifficulty.EASY : source.difficulty();
        return new Sample(new SummaryInput(source.articleId(), source.title(), content), difficulty);
    }

    private VariantResult summarize(Variant variant, List<ArticleTrial> trials) {
        TokenUsage tokens = TokenUsage.ZERO;
        long calls = 0;
        int passed = 0;
        Map<String, Integer> problemCounts = new LinkedHashMap<>();
        for (ArticleTrial trial : trials) {
            tokens = tokens.plus(trial.tokens());
            calls += trial.calls();
            passed += trial.passed() ? 1 : 0;
            trial.problems().forEach(problem -> problemCounts.merge(problemKey(problem), 1, Integer::sum));
        }
        int count = trials.size();
        return new VariantResult(variant, count, passed, count == 0 ? 0 : round(100.0 * passed / count), calls,
            count == 0 ? 0 : round((double) calls / count), tokens.inputTokens(), tokens.cacheWriteTokens(),
            tokens.cacheReadTokens(), tokens.outputTokens(),
            calls == 0 ? 0 : Math.round((double) tokens.outputTokens() / calls),
            Math.round(cost(tokens) * 10000) / 10000.0, problemCounts, trials);
    }

    // "모드: 사유1 | 사유2"에서 모드와 첫 사유만 남기고 숫자를 지워 같은 규칙끼리 묶는다
    static String problemKey(String problem) {
        String first = problem.split(" \\| ")[0];
        String normalized = first.replaceAll("\\d+", "#");
        return normalized.length() > 60 ? normalized.substring(0, 60) : normalized;
    }

    private double cost(TokenUsage usage) {
        return (usage.inputTokens() * anthropicProperties.inputPricePerMillionTokens()
            + usage.outputTokens() * anthropicProperties.outputPricePerMillionTokens()
            + usage.cacheWriteTokens() * anthropicProperties.cacheWritePricePerMillionTokens()
            + usage.cacheReadTokens() * anthropicProperties.cacheReadPricePerMillionTokens()) / 1_000_000;
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private record Sample(SummaryInput input, ArticleDifficulty difficulty) {
    }

    private record Samples(List<Sample> inputs, List<Long> skipped) {
    }

    /**
     * @param fetchedFeeds    RSS를 받아 온 Feed 수
     * @param withContent     이 서비스일에 본문이 남아 요약 실험에 바로 쓸 수 있는 기사 수
     */
    public record SeedResult(LocalDate serviceDate, int fetchedFeeds, List<Long> failedFeedIds, int savedArticles,
                             List<Long> saveFailedFeedIds, int withContent) {
    }

    /**
     * 비교할 설정. 비운 값은 yaml(ai.summary) 값을 쓴다.
     *
     * @param thinking       첫 시도·재작성의 생각 설정(adaptive·disabled)
     * @param repairThinking 형식만 고치는 수선의 생각 설정(adaptive·disabled)
     * @param effort         첫 시도 effort(low·medium·high)
     */
    public record Variant(String name, String thinking, String repairThinking, String effort,
                          String regenerateEffort, String repairEffort) {
    }

    /**
     * @param skippedArticleIds 원문을 다시 가져오지 못해 뺀 기사
     * @param spentUsd          모든 변형의 예상 비용 합(yaml 가격 기준)
     * @param stoppedByBudget   예산을 넘어 중간에 멈췄는지
     */
    public record ExperimentResult(LocalDate serviceDate, int articles, List<Long> skippedArticleIds,
                                   double budgetUsd, double spentUsd, boolean stoppedByBudget,
                                   List<VariantResult> variants) {
    }

    /**
     * @param passRate           검증을 통과한 기사 비율(%)
     * @param avgCalls           기사 하나에 쓴 평균 호출 수(재시도 포함)
     * @param avgOutputPerCall   호출 한 번의 평균 출력 토큰(생각 토큰 포함)
     * @param estimatedCostUsd   예상 비용(yaml 가격 기준)
     * @param problemCounts      실패 사유별 횟수("모드: 첫 사유")
     */
    public record VariantResult(Variant variant, int articles, int passed, double passRate, long calls,
                                double avgCalls, long inputTokens, long cacheWriteTokens, long cacheReadTokens,
                                long outputTokens, long avgOutputPerCall, double estimatedCostUsd,
                                Map<String, Integer> problemCounts, List<ArticleTrial> items) {
    }

    /**
     * @param sentences 검증을 통과한 3문장 요약. 실패했으면 비어 있다
     * @param problems  시도마다 실패한 사유
     */
    public record ArticleTrial(Long articleId, String title, boolean passed, long calls, TokenUsage tokens,
                               List<String> sentences, List<String> problems) {
    }
}

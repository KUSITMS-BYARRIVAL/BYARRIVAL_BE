package com.byarrival.domain.article.service;

import com.byarrival.domain.article.config.ArticleSelectionProperties;
import com.byarrival.domain.article.entity.Article;
import com.byarrival.domain.article.entity.ArticleContent;
import com.byarrival.domain.article.repository.ArticleContentRepository;
import com.byarrival.domain.article.repository.ArticleRepository;
import com.byarrival.domain.article.repository.ArticleRepository.CategoryArticleCount;
import com.byarrival.domain.article.service.ArticleStoryMatcher.Story;
import com.byarrival.domain.category.service.CategoryMappingService;
import com.byarrival.domain.feed.dto.FetchedFeed;
import com.byarrival.domain.feed.dto.RssItem;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기사 수집의 DB 작업. 크롤링(외부 호출) 전에 저장할 후보를 고르고, 크롤링이 끝난 뒤 한 트랜잭션으로 저장한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleSaveService {

    private final ArticleRepository articleRepository;
    private final ArticleContentRepository articleContentRepository;
    private final CategoryMappingService categoryMappingService;
    private final ArticleSelectionProperties selectionProperties;
    private final ArticleTextInspector textInspector;
    private final ArticleStoryMatcher storyMatcher;

    /**
     * Feed의 Item 중 아직 저장되지 않은 기사를 Feed 순서대로 고르고, 카테고리별로 더 저장할 수 있는 수와
     * 같은 서비스일에 이미 고른 기사의 사건을 구한다. 이미 저장된 기사(GUID나 URL이 같음), 컬럼 길이를 넘는 기사,
     * 제목을 읽을 수 없는 기사(외국어, 깨진 글자), 사진 기사([사진]·[포토] 말머리),
     * 뉴스가 아닌 기사([오늘의 운세]·[미리보는 ○○신문]·[영상]·[부고]·[인사] 말머리)는 뺀다.
     */
    /**
     * 그 서비스일 기사를 모두 지운다. 운영자 새로고침이 같은 기사를 다시 수집할 수 있게 한다(GUID·URL은 전체에서 유일).
     * 노선이 가리키는 기사가 있으면 외래 키 제약으로 실패하므로, 아직 노출되지 않은 서비스일에만 쓴다.
     *
     * @return 지운 기사 수
     */
    @Transactional
    public int deleteByServiceDate(LocalDate serviceDate) {
        articleRepository.clearDuplicatesOf(serviceDate);
        return articleRepository.deleteByServiceDate(serviceDate);
    }

    /**
     * 위 후보 중 바로 전 서비스일에 이미 고른 기사와 같은 사건은 뺀다. 이틀 전 기사와는 비교하지 않으므로, 전날 나오지 않은 사건은
     * 다시 고를 수 있다. 남은 후보는 종합 헤드라인에도 오른 사건을 앞에 두고, 각 묶음 안에서는 Feed 순서를 지킨다.
     *
     * @param headlineStories 종합 헤드라인 RSS 기사의 사건. 비어 있으면 Feed 순서 그대로 둔다.
     */
    @Transactional(readOnly = true)
    public CollectPlan plan(FetchedFeed feed, LocalDate serviceDate, List<Story> headlineStories) {
        List<RssItem> items = feed.items().stream()
            .filter(item -> fitsColumns(feed.feedId(), item))
            .filter(item -> hasReadableTitle(feed.feedId(), item))
            .toList();
        Set<String> knownGuids = new HashSet<>(findExistingGuids(items));
        Set<String> knownUrls = new HashSet<>(findExistingUrls(items));
        Map<String, Long> categoryIds = categoryMappingService.getCategoryIds(feed.feedId());

        List<ArticleCandidate> mapped = new ArrayList<>();
        List<ArticleCandidate> unmapped = new ArrayList<>();
        for (RssItem item : items) {
            boolean duplicateGuid = item.guid() != null && knownGuids.contains(item.guid());
            if (duplicateGuid || knownUrls.contains(item.link())) {
                continue;
            }
            // 두 검사를 모두 통과한 기사만 등록해야, 건너뛴 기사의 GUID 때문에 다른 신규 기사가 빠지지 않는다
            if (item.guid() != null) {
                knownGuids.add(item.guid());
            }
            knownUrls.add(item.link());
            ArticleCandidate candidate = toCandidate(feed, item, categoryIds);
            (candidate.categoryId() == null ? unmapped : mapped).add(candidate);
        }

        int skipped = feed.items().size() - mapped.size() - unmapped.size();
        log.info("[ArticleCollect] feedId={} Item {}건 중 신규 {}건 (카테고리 미매핑 {}건), 제외 {}건 (중복·길이 초과·제목·사진·말머리)",
            feed.feedId(), feed.items().size(), mapped.size() + unmapped.size(), unmapped.size(), skipped);
        List<ArticleCandidate> fresh = withoutPreviousDayStories(feed.feedId(), mapped, serviceDate);
        List<ArticleCandidate> ordered = headlinesFirst(feed.feedId(), fresh, headlineStories);
        return new CollectPlan(ordered, unmapped, remainingByCategory(ordered, serviceDate), pickedStories(serviceDate));
    }

    private List<ArticleCandidate> withoutPreviousDayStories(Long feedId, List<ArticleCandidate> candidates,
        LocalDate serviceDate) {
        List<Story> previous = pickedStories(serviceDate.minusDays(1));
        if (previous.isEmpty()) {
            return candidates;
        }
        List<ArticleCandidate> fresh = candidates.stream()
            .filter(candidate -> previous.stream().noneMatch(story -> storyMatcher.isSameStory(story, candidate.story())))
            .toList();
        if (fresh.size() < candidates.size()) {
            log.info("[ArticleCollect] feedId={} 전날 고른 사건과 같아 제외 {}건", feedId, candidates.size() - fresh.size());
        }
        return fresh;
    }

    private List<ArticleCandidate> headlinesFirst(Long feedId, List<ArticleCandidate> candidates,
        List<Story> headlineStories) {
        if (headlineStories.isEmpty()) {
            return candidates;
        }
        List<ArticleCandidate> headlines = new ArrayList<>();
        List<ArticleCandidate> others = new ArrayList<>();
        for (ArticleCandidate candidate : candidates) {
            boolean headline = headlineStories.stream()
                .anyMatch(story -> storyMatcher.isSameStory(story, candidate.story()));
            (headline ? headlines : others).add(candidate);
        }
        log.info("[ArticleCollect] feedId={} 종합 헤드라인 사건 {}건을 먼저 고름", feedId, headlines.size());
        headlines.addAll(others);
        return headlines;
    }

    @Transactional(readOnly = true)
    public Set<String> findExistingSourceUrls(Collection<String> sourceUrls) {
        return sourceUrls.isEmpty() ? Set.of() : Set.copyOf(articleRepository.findExistingSourceUrls(sourceUrls));
    }

    /**
     * @return 활성 서비스 카테고리별로 이 서비스일에 저장된 기사 수. 저장된 기사가 없는 카테고리는 0
     */
    /**
     * 활성 카테고리별 추천 후보(RSS-08) 기사 수. 기사가 없는 카테고리는 0으로 채운다.
     */
    @Transactional(readOnly = true)
    public Map<Long, Long> countRecommendableByActiveCategory(LocalDate serviceDate) {
        Set<Long> categoryIds = categoryMappingService.getActiveCategoryIds();
        Map<Long, Long> counts = new HashMap<>();
        if (categoryIds.isEmpty()) {
            return counts;
        }
        categoryIds.forEach(categoryId -> counts.put(categoryId, 0L));
        for (CategoryArticleCount count : articleRepository.countRecommendableByCategory(serviceDate, categoryIds)) {
            counts.put(count.getCategoryId(), count.getArticleCount());
        }
        return counts;
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> countByActiveCategory(LocalDate serviceDate) {
        Set<Long> categoryIds = categoryMappingService.getActiveCategoryIds();
        Map<Long, Long> counts = new HashMap<>();
        if (categoryIds.isEmpty()) {
            return counts;
        }
        categoryIds.forEach(categoryId -> counts.put(categoryId, 0L));
        for (CategoryArticleCount count : articleRepository.countByCategory(serviceDate, categoryIds)) {
            counts.put(count.getCategoryId(), count.getArticleCount());
        }
        return counts;
    }

    /**
     * 기사와 원문 본문을 한 트랜잭션으로 저장한다. 본문이 없는 기사(카테고리 미매핑)는 기사만 저장한다.
     */
    @Transactional
    public int saveAll(List<CollectedArticle> collected) {
        articleRepository.saveAll(collected.stream().map(CollectedArticle::article).toList());
        articleContentRepository.saveAll(collected.stream()
            .filter(item -> item.content() != null)
            .map(item -> ArticleContent.of(item.article(), item.content()))
            .toList());
        return collected.size();
    }

    // 그 서비스일에 이미 고른 기사의 사건. 같은 날 다른 Feed(카테고리)·이전 실행이나 전날 고른 사건을 다시 고르지 않는 데 쓴다.
    private List<Story> pickedStories(LocalDate serviceDate) {
        return articleRepository.findAllByServiceDateAndCategoryIdIsNotNull(serviceDate).stream()
            .map(article -> storyMatcher.storyOf(article.getOriginalUrl(), article.getRawContent(), article.getTitle()))
            .toList();
    }

    private boolean hasReadableTitle(Long feedId, RssItem item) {
        if (!textInspector.isReadableTitle(item.title())) {
            log.warn("[ArticleCollect] feedId={} 제목을 읽을 수 없어 제외 - title={}", feedId, abbreviate(item.title()));
            return false;
        }
        if (textInspector.isPhotoArticle(item.title())) {
            log.info("[ArticleCollect] feedId={} 사진 기사라 제외 - title={}", feedId, abbreviate(item.title()));
            return false;
        }
        if (textInspector.isNonNewsArticle(item.title())) {
            log.info("[ArticleCollect] feedId={} 뉴스가 아닌 말머리라 제외 - title={}", feedId, abbreviate(item.title()));
            return false;
        }
        return true;
    }

    // 같은 서비스일에 이미 저장한 기사 수만큼 뺀다. 배치를 다시 돌려도 카테고리별 최대 수를 넘지 않는다.
    private Map<Long, Integer> remainingByCategory(List<ArticleCandidate> candidates, LocalDate serviceDate) {
        Set<Long> categoryIds = new HashSet<>();
        candidates.forEach(candidate -> categoryIds.add(candidate.categoryId()));
        Map<Long, Integer> remaining = new HashMap<>();
        if (categoryIds.isEmpty()) {
            return remaining;
        }
        int max = selectionProperties.maxArticlesPerCategory();
        categoryIds.forEach(categoryId -> remaining.put(categoryId, max));
        for (CategoryArticleCount count : articleRepository.countByCategory(serviceDate, categoryIds)) {
            remaining.put(count.getCategoryId(), (int) Math.max(0, max - count.getArticleCount()));
        }
        return remaining;
    }

    private ArticleCandidate toCandidate(FetchedFeed feed, RssItem item, Map<String, Long> categoryIds) {
        CategoryMatch category = matchCategory(item, feed.rssCategory(), categoryIds);
        return new ArticleCandidate(feed.feedId(), category.categoryId(), category.rssCategory(),
            pressNameOf(feed, item), item, storyMatcher.storyOf(item.link(), item.content(), item.title()));
    }

    // Item의 category를 순서대로 보고 처음 매핑되는 값을 쓴다. 하나도 매핑되지 않으면 Feed의 category로 매핑한다.
    private CategoryMatch matchCategory(RssItem item, String feedCategory, Map<String, Long> categoryIds) {
        List<String> candidates = new ArrayList<>(item.categories());
        if (feedCategory != null) {
            candidates.add(feedCategory);
        }
        for (String candidate : candidates) {
            Long categoryId = categoryIds.get(candidate);
            if (categoryId != null) {
                return new CategoryMatch(candidate, categoryId);
            }
        }
        String rssCategory = candidates.stream()
            .filter(candidate -> candidate.length() <= Article.MAX_RSS_CATEGORY_LENGTH)
            .findFirst()
            .orElse(null);
        return new CategoryMatch(rssCategory, null);
    }

    // 여러 언론사를 모은 Feed(구글 뉴스)는 Item의 source가 실제 언론사다.
    // 구글 뉴스가 언론사명을 모르면 source에 사이트 주소(https://www.dhtimes.co.kr/)를 넣으므로 도메인(dhtimes.co.kr)만 쓴다.
    private String pressNameOf(FetchedFeed feed, RssItem item) {
        String source = item.source() == null ? null : item.source().strip();
        if (source != null && isHttpUrl(source)) {
            source = hostOf(source);
        }
        if (source == null || source.isEmpty() || source.length() > Article.MAX_PRESS_NAME_LENGTH) {
            return feed.pressName();
        }
        return source;
    }

    private static boolean isHttpUrl(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return null;
            }
            return host.regionMatches(true, 0, "www.", 0, 4) ? host.substring(4) : host;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean fitsColumns(Long feedId, RssItem item) {
        boolean fits = item.title().length() <= Article.MAX_TITLE_LENGTH
            && item.link().length() <= Article.MAX_ORIGINAL_URL_LENGTH
            && (item.guid() == null || item.guid().length() <= Article.MAX_GUID_LENGTH);
        if (!fits) {
            log.warn("[ArticleCollect] feedId={} 길이 초과로 제외 - url={}", feedId, abbreviate(item.link()));
        }
        return fits;
    }

    private Collection<String> findExistingGuids(List<RssItem> items) {
        List<String> guids = items.stream().map(RssItem::guid).filter(Objects::nonNull).distinct().toList();
        return guids.isEmpty() ? List.of() : articleRepository.findExistingGuids(guids);
    }

    private Collection<String> findExistingUrls(List<RssItem> items) {
        List<String> urls = items.stream().map(RssItem::link).distinct().toList();
        return urls.isEmpty() ? List.of() : articleRepository.findExistingOriginalUrls(urls);
    }

    private String abbreviate(String value) {
        return value.length() <= 200 ? value : value.substring(0, 200) + "...";
    }

    /**
     * @param mapped             카테고리가 매핑된 신규 기사. 종합 헤드라인 사건을 앞에 두고, 그 안에서는 Feed 순서(주요도 순)를 지킨다.
     * @param unmapped           카테고리가 매핑되지 않은 신규 기사. 추천 대상이 아니라 크롤링하지 않고 검수용으로만 저장한다.
     * @param remainingByCategory 카테고리별로 더 저장할 수 있는 기사 수
     * @param pickedStories      같은 서비스일에 이미 고른 기사의 사건
     */
    public record CollectPlan(
        List<ArticleCandidate> mapped,
        List<ArticleCandidate> unmapped,
        Map<Long, Integer> remainingByCategory,
        List<Story> pickedStories
    ) {

        public CollectPlan {
            mapped = List.copyOf(mapped);
            unmapped = List.copyOf(unmapped);
            remainingByCategory = Map.copyOf(remainingByCategory);
            pickedStories = List.copyOf(pickedStories);
        }
    }

    /**
     * 저장할 기사와 원문 본문. 원문을 크롤링하지 않은 기사는 content가 null이다.
     */
    public record CollectedArticle(Article article, String content) {
    }

    /**
     * 저장 후보 기사. 카테고리가 매핑되지 않았으면 categoryId가 null이다.
     */
    public record ArticleCandidate(Long feedId, Long categoryId, String rssCategory, String pressName, RssItem item,
        Story story) {

        public Article toArticle(LocalDate serviceDate) {
            return Article.collected()
                .feedId(feedId)
                .categoryId(categoryId)
                .guid(item.guid())
                .originalUrl(item.link())
                .title(item.title())
                .pressName(pressName)
                .rssCategory(rssCategory)
                .publishedAt(item.publishedAt())
                .rawContent(item.content())
                .serviceDate(serviceDate)
                .build();
        }
    }

    private record CategoryMatch(String rssCategory, Long categoryId) {
    }
}

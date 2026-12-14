package com.byarrival.domain.feed.service;

import com.byarrival.common.monitoring.BatchAlertNotifier;
import com.byarrival.domain.feed.config.RssHeadlineProperties;
import com.byarrival.domain.feed.dto.FeedCollectResult;
import com.byarrival.domain.feed.dto.FetchedFeed;
import com.byarrival.domain.feed.dto.RssItem;
import com.byarrival.domain.feed.entity.RssFeed;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 활성 Feed를 하나씩 호출해 RSS를 파싱한다. 한 Feed가 실패해도 나머지는 계속 수집한다.
 * 호출이나 파싱에 실패한 Feed는 연속 실패를 세고, 기준 횟수에 닿으면 비활성화한다.
 * 종합 헤드라인 RSS도 함께 받는다. 기사 선별 순서에만 쓰므로 받지 못해도 수집 실패로 세지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedCollectService {

    static final String FETCH_FAILURE_METRIC = "byarrival.feed.fetch.failures";
    static final String DEACTIVATED_METRIC = "byarrival.feed.deactivated";

    private final FeedService feedService;
    private final RssFeedFetcher rssFeedFetcher;
    private final RssParser rssParser;
    private final MeterRegistry meterRegistry;
    private final BatchAlertNotifier batchAlertNotifier;
    private final RssHeadlineProperties headlineProperties;
    private final Clock clock;

    // 외부 호출이 트랜잭션을 붙잡지 않도록 트랜잭션을 걸지 않는다.
    public FeedCollectResult collect(LocalDate serviceDate) {
        List<RssFeed> feeds = feedService.getActiveFeeds();
        List<FetchedFeed> fetchedFeeds = new ArrayList<>();
        List<Long> failedFeedIds = new ArrayList<>();
        for (RssFeed feed : feeds) {
            try {
                // 파싱 실패도 수집 실패로 센다. 성공 처리(markFetched)는 실패 횟수를 초기화하므로 파싱까지 끝난 Feed만 넘긴다.
                List<RssItem> items = rssParser.parse(feed.getId(), rssFeedFetcher.fetch(feed.getFeedUrl()));
                fetchedFeeds.add(FetchedFeed.of(feed, items));
            } catch (RuntimeException e) {
                failedFeedIds.add(feed.getId());
                log.warn("[FeedCollect] feedId={} 수집 실패 - {}", feed.getId(), e.getMessage());
            }
        }

        feedService.markFetched(fetchedFeeds.stream().map(FetchedFeed::feedId).toList(), LocalDateTime.now(clock));
        List<Long> deactivatedFeedIds = feedService.recordFailures(failedFeedIds, serviceDate);
        if (!deactivatedFeedIds.isEmpty()) {
            log.warn("[FeedCollect] 연속 실패로 비활성화한 feedIds={}", deactivatedFeedIds);
        }
        recordMonitoring(failedFeedIds, deactivatedFeedIds);
        log.info("[FeedCollect] 활성 Feed {}개 중 {}개 수집", feeds.size(), fetchedFeeds.size());
        return FeedCollectResult.of(fetchedFeeds, failedFeedIds, collectHeadlines());
    }

    // 헤드라인을 받지 못하면 Feed 순서대로 고르면 되므로 경고만 남긴다
    private List<RssItem> collectHeadlines() {
        if (!headlineProperties.enabled()) {
            return List.of();
        }
        try {
            List<RssItem> items = rssParser.parse(null, rssFeedFetcher.fetch(headlineProperties.feedUrl()));
            log.info("[FeedCollect] 종합 헤드라인 {}건 수집", items.size());
            return items;
        } catch (RuntimeException e) {
            log.warn("[FeedCollect] 종합 헤드라인 수집 실패, Feed 순서대로 고름 - {}", e.getMessage());
            return List.of();
        }
    }

    // 모니터링이 실패해도 수집 결과는 그대로 돌려준다
    private void recordMonitoring(List<Long> failedFeedIds, List<Long> deactivatedFeedIds) {
        try {
            meterRegistry.counter(FETCH_FAILURE_METRIC).increment(failedFeedIds.size());
            if (!deactivatedFeedIds.isEmpty()) {
                meterRegistry.counter(DEACTIVATED_METRIC).increment(deactivatedFeedIds.size());
                batchAlertNotifier.send("⚠️ **RSS Feed 자동 비활성화** 연속 수집 실패로 비활성화했습니다. "
                    + "어드민에서 확인 후 다시 활성화하세요.\nfeedIds=" + deactivatedFeedIds);
            }
        } catch (RuntimeException e) {
            log.warn("[FeedCollect] 모니터링 기록 실패 - {}", e.getMessage(), e);
        }
    }
}

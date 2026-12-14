package com.byarrival.domain.feed.dto;

import java.util.List;

/**
 * 활성 Feed 수집 결과. 호출이나 파싱에 실패한 Feed는 failedFeedIds에 담는다.
 *
 * @param headlineItems 종합 헤드라인 RSS의 Item. 받지 못했거나 설정하지 않았으면 비어 있다.
 */
public record FeedCollectResult(List<FetchedFeed> fetchedFeeds, List<Long> failedFeedIds, List<RssItem> headlineItems) {

    public FeedCollectResult {
        fetchedFeeds = List.copyOf(fetchedFeeds);
        failedFeedIds = List.copyOf(failedFeedIds);
        headlineItems = List.copyOf(headlineItems);
    }

    public static FeedCollectResult of(List<FetchedFeed> fetchedFeeds, List<Long> failedFeedIds) {
        return new FeedCollectResult(fetchedFeeds, failedFeedIds, List.of());
    }

    public static FeedCollectResult of(List<FetchedFeed> fetchedFeeds, List<Long> failedFeedIds,
        List<RssItem> headlineItems) {
        return new FeedCollectResult(fetchedFeeds, failedFeedIds, headlineItems);
    }

    // 수집할 Feed가 있었는데 하나도 수집하지 못했다
    public boolean allFailed() {
        return fetchedFeeds.isEmpty() && !failedFeedIds.isEmpty();
    }
}

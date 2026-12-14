package com.byarrival.domain.feed.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 종합 헤드라인 RSS. 여기에도 오른 사건을 카테고리별 선별에서 먼저 뽑는다. 기사를 저장하는 Feed가 아니라 순서를 정하는 데만 쓴다.
 *
 * @param feedUrl 종합 헤드라인 RSS 주소. 비우면 Feed 순서대로만 고른다.
 */
@ConfigurationProperties(prefix = "rss.headline")
public record RssHeadlineProperties(String feedUrl) {

    public boolean enabled() {
        return feedUrl != null && !feedUrl.isBlank();
    }
}

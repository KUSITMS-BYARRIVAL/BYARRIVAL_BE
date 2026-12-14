package com.byarrival.domain.feed.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({RssFetchProperties.class, RssHeadlineProperties.class})
public class RssFetchConfig {
}

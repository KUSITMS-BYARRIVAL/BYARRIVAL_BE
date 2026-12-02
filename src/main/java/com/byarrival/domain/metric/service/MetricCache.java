package com.byarrival.domain.metric.service;

import com.byarrival.domain.metric.config.MetricProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * 지표 응답을 정해진 시간 동안 메모리에 둔다. 같은 조건을 동시에 요청하면 PostHog는 한 번만 조회한다.
 * 실패한 조회는 담지 않는다. 서버가 한 대라 메모리로 충분하고, 배포로 서버가 바뀌면 처음부터 다시 쌓인다.
 */
@Component
public class MetricCache {

    /** 기간·조건 조합이 많아도 메모리를 넘치지 않게 하는 상한. 넘으면 만료된 것부터 비운다 */
    static final int MAX_ENTRIES = 500;

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    public MetricCache(Clock clock, MetricProperties properties) {
        this.clock = clock;
        this.ttl = properties.cacheTtl();
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, Supplier<T> loader) {
        Entry hit = fresh(key);
        if (hit != null) {
            return (T) hit.value();
        }
        Object lock = locks.computeIfAbsent(key, ignored -> new Object());
        synchronized (lock) {
            hit = fresh(key);
            if (hit != null) {
                return (T) hit.value();
            }
            T value = loader.get();
            makeRoom();
            entries.put(key, new Entry(value, clock.instant().plus(ttl)));
            return value;
        }
    }

    private Entry fresh(String key) {
        Entry entry = entries.get(key);
        if (entry == null || !entry.expiresAt().isAfter(clock.instant())) {
            return null;
        }
        return entry;
    }

    private void makeRoom() {
        if (entries.size() < MAX_ENTRIES) {
            return;
        }
        Instant now = clock.instant();
        entries.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
        if (entries.size() >= MAX_ENTRIES) {
            entries.clear();
            locks.clear();
        }
    }

    private record Entry(Object value, Instant expiresAt) {
    }
}

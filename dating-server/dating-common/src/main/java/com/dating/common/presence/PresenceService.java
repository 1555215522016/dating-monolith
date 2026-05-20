package com.dating.common.presence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Component
public class PresenceService {

    public static final long ONLINE_WINDOW_MS = 60_000L;

    private static final Duration RETENTION = Duration.ofDays(1);

    private final StringRedisTemplate redis;
    private final String key;

    public PresenceService(StringRedisTemplate redis, @Value("${app.cache.key-prefix}") String keyPrefix) {
        this.redis = redis;
        this.key = keyPrefix + ":presence:seen";
    }

    public void heartbeat(long userId) {
        long now = System.currentTimeMillis();
        redis.opsForZSet().add(key, String.valueOf(userId), now);
        redis.opsForZSet().removeRangeByScore(key, 0, now - RETENTION.toMillis());
        redis.expire(key, RETENTION);
    }

    public List<Long> onlineUserIds(int limit) {
        long now = System.currentTimeMillis();
        return seenBetween(now - ONLINE_WINDOW_MS, now, limit);
    }

    public List<Long> seenBetween(long fromMs, long toMs, int limit) {
        Set<String> ids = redis.opsForZSet().reverseRangeByScore(key, fromMs, toMs, 0, limit);
        List<Long> result = new ArrayList<>();
        if (ids != null) {
            for (String id : ids) {
                result.add(Long.parseLong(id));
            }
        }
        return result;
    }
}

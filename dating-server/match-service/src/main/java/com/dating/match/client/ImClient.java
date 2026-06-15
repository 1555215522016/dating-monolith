package com.dating.match.client;

import com.dating.common.presence.PresenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

// 在线态来自前端心跳(PresenceService),供机器人计划生成器选人。IM 已移除,不再投递任何消息。
@Component
@RequiredArgsConstructor
public class ImClient {

    private static final int DEFAULT_LIMIT = 5000;
    private static final int MAX_LIMIT = 50000;

    private final PresenceService presenceService;

    public List<Long> listOnlineUserIds(long sinceMs, long untilMs, int limit) {
        return presenceService.seenBetween(sinceMs, untilMs, normalizeLimit(limit));
    }

    // 最近下线:最后一次心跳落在窗口内,且已经超过在线判定时长(即不再在线)。
    public List<Long> listRecentOfflineUsers(long sinceMs, long untilMs, int limit) {
        long offlineBefore = System.currentTimeMillis() - PresenceService.ONLINE_WINDOW_MS;
        long to = Math.min(untilMs, offlineBefore);
        if (to < sinceMs) {
            return List.of();
        }
        return presenceService.seenBetween(sinceMs, to, normalizeLimit(limit));
    }

    private static int normalizeLimit(int limit) {
        if (limit <= 0) return DEFAULT_LIMIT;
        return Math.min(limit, MAX_LIMIT);
    }
}

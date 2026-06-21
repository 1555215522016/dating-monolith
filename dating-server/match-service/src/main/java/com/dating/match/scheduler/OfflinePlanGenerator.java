package com.dating.match.scheduler;

import com.dating.match.client.ImClient;
import com.dating.match.config.DhPlanConfig;
import com.dating.match.constant.CacheKeys;
import com.dating.match.constant.DhTaskScene;
import com.dating.match.manager.DhInteractionTaskManager;
import com.dating.match.service.DhPlanGeneratorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.redis.connection.StringRedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * OfflinePlanGenerator — 每 20 分钟扫"离线满 20min"的真人,给他们排一波 OFFLINE 计划任务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OfflinePlanGenerator {

    private final DhPlanConfig dhPlanConfig;
    private final ImClient imClient;
    private final DhInteractionTaskManager taskManager;
    private final DhPlanGeneratorService generatorService;
    private final StringRedisTemplate redis;

    @Scheduled(fixedDelay = 1_200_000)
    @SchedulerLock(name = "match-dh-offline-sweep", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void run() {
        long t0 = System.currentTimeMillis();
        long now = Instant.now().toEpochMilli();
        long lookbackMs = dhPlanConfig.getOfflineLookbackSeconds() * 1000L;
        long thresholdMs = dhPlanConfig.getOfflineThresholdSeconds() * 1000L;

        long cursor = readCursorOrInit(now - lookbackMs);
        // since 至少不能早于 now - 3h(防扫太远历史);until = now - 20min(刚下线的不抓)
        long since = Math.max(cursor, now - lookbackMs);
        long until = now - thresholdMs;
        if (until <= since) {
            log.debug("OfflinePlanGenerator empty window: since={} until={}", since, until);
            advanceCursor(now - thresholdMs);
            return;
        }

        // 1) 选人:本窗口内已收口下线的真人
        List<Long> offline = imClient.listRecentOfflineUsers(since, until, dhPlanConfig.getBhBatchLimit());
        if (offline.isEmpty()) {
            advanceCursor(now - thresholdMs);
            log.debug("OfflinePlanGenerator no offline in window: since={} until={}", since, until);
            return;
        }

        // 2) 过滤一:lastScene 闸(Redis Pipeline 批量 GET)
        List<Long> afterLastScene = filterByLastScene(offline);
        if (afterLastScene.isEmpty()) {
            advanceCursor(now - thresholdMs);
            return;
        }

        // 3) 过滤二:任务表 dedup(已有未执行 OFFLINE 任务的 BH 跳过)
        Set<Long> existing = taskManager.findExistingToUserIdsByScene(afterLastScene, DhTaskScene.OFFLINE);
        List<Long> candidates = new ArrayList<>(afterLastScene.size());
        for (Long uid : afterLastScene) if (!existing.contains(uid)) candidates.add(uid);
        if (candidates.isEmpty()) {
            advanceCursor(now - thresholdMs);
            return;
        }

        // 4) 调公共生成服务(多线程获取 + 批量 INSERT)
        List<Long> generated = generatorService.runPlan(DhTaskScene.OFFLINE, candidates);

        // 5) 收尾:Redis Pipeline 批量写 last_scene=OFFLINE(不写 cooldown)
        markOfflineInPipeline(generated);

        advanceCursor(now - thresholdMs);
        log.info("OfflinePlanGenerator done: offline={} afterLastScene={} afterDedup={} generated={} elapsedMs={}",
                offline.size(), afterLastScene.size(), candidates.size(), generated.size(),
                System.currentTimeMillis() - t0);
    }

    /** 首次启动 / Redis 丢失 → 初始化为传入的兜底值。 */
    private long readCursorOrInit(long initIfMissing) {
        String s = redis.opsForValue().get(CacheKeys.DH_PLAN_CURSOR_OFFLINE);
        if (s == null) {
            redis.opsForValue().set(CacheKeys.DH_PLAN_CURSOR_OFFLINE, String.valueOf(initIfMissing));
            return initIfMissing;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            log.warn("OfflinePlanGenerator cursor corrupted: {};reset", s);
            redis.opsForValue().set(CacheKeys.DH_PLAN_CURSOR_OFFLINE, String.valueOf(initIfMissing));
            return initIfMissing;
        }
    }

    /** 本轮结束 → cursor = now - 20min(留 20min 重叠窗口) */
    private void advanceCursor(long newCursorMs) {
        redis.opsForValue().set(CacheKeys.DH_PLAN_CURSOR_OFFLINE, String.valueOf(newCursorMs));
    }

    /** Redis Pipeline 批量过滤掉 last_scene == OFFLINE 的用户 */
    private List<Long> filterByLastScene(List<Long> userIds) {
        if (userIds.isEmpty()) return Collections.emptyList();
        List<Object> scenes = redis.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection strConn = (StringRedisConnection) connection;
            for (Long uid : userIds) {
                strConn.get(CacheKeys.dhPlanLastScene(uid));
            }
            return null;
        });
        List<Long> ok = new ArrayList<>(userIds.size());
        for (int i = 0; i < userIds.size(); i++) {
            Object last = scenes.get(i);
            if (!DhTaskScene.LAST_SCENE_OFFLINE.equals(last)) {
                ok.add(userIds.get(i));
            }
        }
        return ok;
    }

    /** Redis Pipeline 批量标记 last_scene=OFFLINE */
    private void markOfflineInPipeline(List<Long> generated) {
        if (generated == null || generated.isEmpty()) return;
        redis.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection strConn = (StringRedisConnection) connection;
            for (Long uid : generated) {
                strConn.set(CacheKeys.dhPlanLastScene(uid), DhTaskScene.LAST_SCENE_OFFLINE);
            }
            return null;
        });
    }
}

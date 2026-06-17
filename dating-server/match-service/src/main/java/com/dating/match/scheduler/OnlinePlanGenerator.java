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
 * OnlinePlanGenerator — 每 1 分钟扫"本周期新上线"的真人,给他们排 ONLINE 计划任务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnlinePlanGenerator {

    private static final long INITIAL_LOOKBACK_MS = 60_000L;     // 首次启动游标:now - 1min

    private final DhPlanConfig dhPlanConfig;
    private final ImClient imClient;
    private final DhInteractionTaskManager taskManager;
    private final DhPlanGeneratorService generatorService;
    private final StringRedisTemplate redis;

    @Scheduled(fixedDelay = 60_000)
    @SchedulerLock(name = "match-dh-online-sweep", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void run() {
        long t0 = System.currentTimeMillis();
        long now = Instant.now().toEpochMilli();
        long cursor = readCursorOrInit(now);
        long maxLookback = dhPlanConfig.getOnlineLookbackSeconds() * 1000L;
        if (now - cursor > maxLookback) {
            log.warn("OnlinePlanGenerator cursor too stale: lagMs={} maxLookbackMs={};reset cursor",
                    now - cursor, maxLookback);
            cursor = now - INITIAL_LOOKBACK_MS;
        }

        // 1) 选人:本窗口内新上线的真人
        List<Long> online = imClient.listOnlineUserIds(cursor, now, dhPlanConfig.getBhBatchLimit());
        if (online.isEmpty()) {
            advanceCursor(now);
            log.debug("OnlinePlanGenerator no online in window: cursorMs={} nowMs={}", cursor, now);
            return;
        }

        // 2) 过滤一:cooldown 闸(Redis Pipeline 批量 EXISTS)
        List<Long> afterCooldown = filterOutCooldown(online);
        if (afterCooldown.isEmpty()) {
            advanceCursor(now);
            return;
        }

        // 3) 过滤二:任务表 dedup(已有未执行 ONLINE 任务的 BH 跳过)
        Set<Long> existing = taskManager.findExistingToUserIdsByScene(afterCooldown, DhTaskScene.ONLINE);
        List<Long> candidates = new ArrayList<>(afterCooldown.size());
        for (Long uid : afterCooldown) if (!existing.contains(uid)) candidates.add(uid);
        if (candidates.isEmpty()) {
            advanceCursor(now);
            return;
        }

        // 4) 调公共生成服务(多线程获取 + 批量 INSERT)
        List<Long> generated = generatorService.runPlan(DhTaskScene.ONLINE, candidates);

        // 5) 收尾:Redis Pipeline 批量写 cooldown(2h) + last_scene=ONLINE
        markGeneratedInPipeline(generated);

        advanceCursor(now);
        log.info("OnlinePlanGenerator done: online={} afterCooldown={} afterDedup={} generated={} elapsedMs={}",
                online.size(), afterCooldown.size(), candidates.size(), generated.size(),
                System.currentTimeMillis() - t0);
    }

    /** 读游标,首次启动 / Redis 丢失 → 初始化为 now - 1min。 */
    private long readCursorOrInit(long now) {
        String s = redis.opsForValue().get(CacheKeys.DH_PLAN_CURSOR_ONLINE);
        if (s == null) {
            long init = now - INITIAL_LOOKBACK_MS;
            redis.opsForValue().set(CacheKeys.DH_PLAN_CURSOR_ONLINE, String.valueOf(init));
            return init;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            log.warn("OnlinePlanGenerator cursor corrupted: {};reset", s);
            long init = now - INITIAL_LOOKBACK_MS;
            redis.opsForValue().set(CacheKeys.DH_PLAN_CURSOR_ONLINE, String.valueOf(init));
            return init;
        }
    }

    /** 本轮结束 → cursor = now(下一轮拉 [now, now+1min] 内新上线) */
    private void advanceCursor(long now) {
        redis.opsForValue().set(CacheKeys.DH_PLAN_CURSOR_ONLINE, String.valueOf(now));
    }

    /** Redis Pipeline 批量过滤 cooldown(单次网络 RTT 完成 N 个 EXISTS) */
    private List<Long> filterOutCooldown(List<Long> userIds) {
        if (userIds.isEmpty()) return Collections.emptyList();
        List<Object> hits = redis.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection strConn = (StringRedisConnection) connection;
            for (Long uid : userIds) {
                strConn.exists(CacheKeys.dhPlanCooldown(uid));
            }
            return null;
        });
        List<Long> ok = new ArrayList<>(userIds.size());
        for (int i = 0; i < userIds.size(); i++) {
            if (!Boolean.TRUE.equals(hits.get(i))) {
                ok.add(userIds.get(i));
            }
        }
        return ok;
    }

    /** Redis Pipeline 批量写入 2h cooldown 与 last_scene=ONLINE */
    private void markGeneratedInPipeline(List<Long> generated) {
        if (generated == null || generated.isEmpty()) return;
        long ttlSeconds = CacheKeys.DH_PLAN_COOLDOWN_TTL.getSeconds();
        redis.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection strConn = (StringRedisConnection) connection;
            for (Long uid : generated) {
                strConn.setEx(CacheKeys.dhPlanCooldown(uid), ttlSeconds, "1");
                strConn.set(CacheKeys.dhPlanLastScene(uid), DhTaskScene.LAST_SCENE_ONLINE);
            }
            return null;
        });
    }
}

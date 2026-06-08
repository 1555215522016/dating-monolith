package com.dating.match.service;

import com.dating.match.client.UserClient;
import com.dating.match.config.DhPlanConfig;
import com.dating.match.constant.DhTaskAction;
import com.dating.match.entity.DhInteractionTask;
import com.dating.match.manager.DhInteractionTaskManager;
import com.dating.match.manager.LikeRecordManager;
import com.dating.match.manager.MatchManager;
import com.dating.match.manager.VisitRecordManager;
import com.dating.youjianxin.proto.user.Candidate;
import com.dating.youjianxin.proto.user.Gender;
import com.dating.youjianxin.proto.user.UserProfile;
import com.dating.youjianxin.proto.user.UserType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;

/**
 * DH 模拟计划公共生成逻辑(ONLINE / OFFLINE 共用)。
 *
 * <p>流程:
 * <ol>
 *   <li>批量拉取 BH profile</li>
 *   <li>通过 {@code dhPlanExecutor} 多线程并行查询每个 BH 的 24h cap、防穿帮排除集合与 DH 候选池,构建待写任务列表</li>
 *   <li>主线程扇入汇总后,通过 {@link DhInteractionTaskManager#insertBatch} 按 500 条分片做 Multi-row INSERT</li>
 * </ol>
 */
@Slf4j
@Service
public class DhPlanGeneratorService {

    /** 召回宽过滤:L2 等价(age ±10 / beauty ±25 / 不限人种),保证 candidate 充足 */
    private static final int AGE_HALF_WINDOW = 10;
    private static final int BEAUTY_HALF_WINDOW = 25;
    private static final int CAP_LOOKBACK_HOURS = 24;

    private final DhPlanConfig dhPlanConfig;
    private final UserClient userClient;
    private final LikeRecordManager likeRecordManager;
    private final VisitRecordManager visitRecordManager;
    private final MatchManager matchManager;
    private final DhInteractionTaskManager taskManager;
    private final Executor dhPlanExecutor;

    public DhPlanGeneratorService(DhPlanConfig dhPlanConfig,
                                  UserClient userClient,
                                  LikeRecordManager likeRecordManager,
                                  VisitRecordManager visitRecordManager,
                                  MatchManager matchManager,
                                  DhInteractionTaskManager taskManager,
                                  @Qualifier("dhPlanExecutor") Executor dhPlanExecutor) {
        this.dhPlanConfig = dhPlanConfig;
        this.userClient = userClient;
        this.likeRecordManager = likeRecordManager;
        this.visitRecordManager = visitRecordManager;
        this.matchManager = matchManager;
        this.taskManager = taskManager;
        this.dhPlanExecutor = dhPlanExecutor;
    }

    private record BhPlanResult(long bhUserId, List<DhInteractionTask> tasks) {
        static final BhPlanResult EMPTY = new BhPlanResult(0L, Collections.emptyList());
    }

    /**
     * 给一批 BH 跑生成:多线程并行获取 + 主线程批量 INSERT。
     *
     * @return 实际生成了至少一条任务行的 BH user_id 子集;调用方据此 SET cooldown / last_scene。
     */
    public List<Long> runPlan(short scene, List<Long> candidateBhUserIds) {
        if (candidateBhUserIds == null || candidateBhUserIds.isEmpty()) return Collections.emptyList();

        // 1) 批量拉 profile(单次 batchGetProfile 上限 200,大批量自行分片)
        List<UserProfile> profiles = batchProfiles(candidateBhUserIds);
        if (profiles.isEmpty()) return Collections.emptyList();

        DhPlanConfig.IntRange range = dhPlanConfig.countRangeForScene(scene == 1);
        int windowMin = dhPlanConfig.executeWindowMinForScene(scene == 1);

        // 2) 多线程并行计算每个 BH 的待写任务(只读 DB,不写库)
        List<CompletableFuture<BhPlanResult>> futures = new ArrayList<>(profiles.size());
        for (UserProfile p : profiles) {
            CompletableFuture<BhPlanResult> f = CompletableFuture.supplyAsync(
                    () -> buildTasksForBh(p, scene, range, windowMin),
                    dhPlanExecutor
            ).exceptionally(ex -> {
                log.warn("dh-plan buildTasksForBh failed bh={} scene={}", p.getUserId(), scene, ex);
                return BhPlanResult.EMPTY;
            });
            futures.add(f);
        }

        // 3) 扇入汇总所有线程的结果
        List<Long> generated = new ArrayList<>();
        List<DhInteractionTask> allTasks = new ArrayList<>();
        for (CompletableFuture<BhPlanResult> f : futures) {
            BhPlanResult r = f.join();
            if (!r.tasks().isEmpty()) {
                generated.add(r.bhUserId());
                allTasks.addAll(r.tasks());
            }
        }

        // 4) 批量 IO 一次性分片落库
        if (!allTasks.isEmpty()) {
            taskManager.insertBatch(allTasks);
        }
        return generated;
    }

    /**
     * 为单个 BH 构建本轮 DH 互动任务列表(纯内存组装,由主线程统一批量写入)。
     */
    private BhPlanResult buildTasksForBh(UserProfile bh, short scene,
                                         DhPlanConfig.IntRange range, int windowMin) {
        long bhId = bh.getUserId();

        // ── 类型闸:DH 不接收互动
        if (bh.getUserType() != UserType.USER_TYPE_BH) {
            log.debug("dh-plan skip non-BH user={} type={}", bhId, bh.getUserType());
            return BhPlanResult.EMPTY;
        }

        // ── 24h cap 检查:like / visit 各自剩余配额
        long usedLikes = likeRecordManager.countRecentDhLikes(bhId, CAP_LOOKBACK_HOURS);
        long usedVisits = visitRecordManager.countRecentDhVisits(bhId, CAP_LOOKBACK_HOURS);
        int remLike = Math.max(0, dhPlanConfig.getDailyDhLikeCap() - (int) usedLikes);
        int remVisit = Math.max(0, dhPlanConfig.getDailyDhVisitCap() - (int) usedVisits);
        if (remLike == 0 && remVisit == 0) {
            log.debug("dh-plan skip bh={} both caps reached (likes={}, visits={})",
                    bhId, usedLikes, usedVisits);
            return BhPlanResult.EMPTY;
        }

        // ── 决定本轮 LIKE / VISIT 数
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int targetCount = randomInRange(rnd, range.getMin(), range.getMax());
        int targetLike = (int) Math.round(targetCount * (1.0 - dhPlanConfig.getVisitRatio()));
        int targetVisit = targetCount - targetLike;
        int finalLike = Math.min(targetLike, remLike);
        int finalVisit = Math.min(targetVisit, remVisit);
        int needDh = finalLike + finalVisit;
        if (needDh == 0) {
            log.debug("dh-plan skip bh={} after cap clamp (target={} likes={} visits={})",
                    bhId, targetCount, finalLike, finalVisit);
            return BhPlanResult.EMPTY;
        }

        // ── exclude_user_ids:已 like / visit 过的 DH + 已配对的 partner
        Set<Long> exclude = collectExcludeUserIds(bhId);
        exclude.add(bhId);

        // ── 召回 DH 候选池
        Gender targetGender = (bh.getGender() == Gender.GENDER_MALE)
                ? Gender.GENDER_FEMALE : Gender.GENDER_MALE;
        int age = Math.max(18, bh.getAge());
        int beauty = clamp(bh.getBeautyScore(), 0, 100);
        List<Candidate> pool = userClient.listDhCandidates(
                targetGender,
                Math.max(18, age - AGE_HALF_WINDOW),
                Math.min(99, age + AGE_HALF_WINDOW),
                Math.max(0, beauty - BEAUTY_HALF_WINDOW),
                Math.min(100, beauty + BEAUTY_HALF_WINDOW),
                null,
                new ArrayList<>(exclude),
                dhPlanConfig.getCandidatePoolSize());
        if (pool.isEmpty()) {
            log.debug("dh-plan skip bh={} listDhCandidates returned empty pool", bhId);
            return BhPlanResult.EMPTY;
        }

        // ── 候选不够 → 缩到能给的数量,LIKE/VISIT 比例尽量保持
        if (pool.size() < needDh) {
            int shrink = needDh - pool.size();
            int shrinkVisit = Math.min(shrink, finalVisit);
            finalVisit -= shrinkVisit;
            int leftover = shrink - shrinkVisit;
            finalLike = Math.max(0, finalLike - leftover);
            needDh = finalLike + finalVisit;
            if (needDh == 0) return BhPlanResult.EMPTY;
        }

        // ── 随机洗牌后切前 needDh 个 DH,前 finalLike 个跑 LIKE,剩下跑 VISIT
        List<Candidate> shuffled = new ArrayList<>(pool);
        Collections.shuffle(shuffled, rnd);
        List<Candidate> picked = shuffled.subList(0, needDh);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        long windowMs = windowMin * 60_000L;
        List<DhInteractionTask> tasks = new ArrayList<>(picked.size());
        for (int i = 0; i < picked.size(); i++) {
            Candidate dh = picked.get(i);
            boolean isLike = i < finalLike;
            short action = isLike ? DhTaskAction.LIKE : DhTaskAction.VISIT;
            String content = isLike ? pickTemplate(rnd, bh.getGender()) : null;
            OffsetDateTime executeAt = now.plus(Duration.ofMillis(rnd.nextLong(windowMs + 1)));

            DhInteractionTask task = new DhInteractionTask();
            task.setFromUserId(dh.getUserId());
            task.setToUserId(bhId);
            task.setAction(action);
            task.setScene(scene);
            task.setExecuteTime(executeAt);
            task.setLikeContent(content);
            tasks.add(task);
        }
        log.info("dh-plan built bh={} scene={} likes={} visits={} (pool={}, exclude={})",
                bhId, scene, finalLike, finalVisit, pool.size(), exclude.size());
        return new BhPlanResult(bhId, tasks);
    }

    /**
     * UNION 三路 exclude_user_ids(docs §6.4 防穿帮 #2)。
     */
    private Set<Long> collectExcludeUserIds(long bhId) {
        Set<Long> exclude = new HashSet<>();
        exclude.addAll(likeRecordManager.likedFromIdsOf(bhId));
        exclude.addAll(visitRecordManager.visitedFromIdsOf(bhId));
        exclude.addAll(matchManager.listFriendUserIds(bhId, 1000));
        return exclude;
    }

    /**
     * 按目标 BH 的 gender 过滤 templates,优先精确匹配,fallback 到 ANY,再 fallback 到全集。
     */
    private String pickTemplate(ThreadLocalRandom rnd, Gender bhGender) {
        List<DhPlanConfig.TemplateEntry> all = dhPlanConfig.getLikeContentTemplates();
        if (all == null || all.isEmpty()) return null;

        String genderTag = switch (bhGender) {
            case GENDER_MALE -> "MALE";
            case GENDER_FEMALE -> "FEMALE";
            default -> "ANY";
        };
        List<DhPlanConfig.TemplateEntry> matched = new ArrayList<>();
        for (DhPlanConfig.TemplateEntry t : all) {
            String pref = t.getGenderPref() == null ? "ANY" : t.getGenderPref().toUpperCase();
            if (pref.equals(genderTag) || "ANY".equals(pref)) matched.add(t);
        }
        List<DhPlanConfig.TemplateEntry> use = matched.isEmpty() ? all : matched;
        DhPlanConfig.TemplateEntry pick = use.get(rnd.nextInt(use.size()));
        return pick.getContent();
    }

    private List<UserProfile> batchProfiles(List<Long> userIds) {
        List<UserProfile> all = new ArrayList<>(userIds.size());
        final int chunk = 200;
        for (int i = 0; i < userIds.size(); i += chunk) {
            List<Long> sub = userIds.subList(i, Math.min(i + chunk, userIds.size()));
            try {
                all.addAll(userClient.batchGetProfiles(sub));
            } catch (Exception e) {
                log.warn("dh-plan batchGetProfiles failed for chunk size={}", sub.size(), e);
            }
        }
        return all;
    }

    private static int randomInRange(ThreadLocalRandom rnd, int min, int max) {
        if (max < min) return min;
        return rnd.nextInt(min, max + 1);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}

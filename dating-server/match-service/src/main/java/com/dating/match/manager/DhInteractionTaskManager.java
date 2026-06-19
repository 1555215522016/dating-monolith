package com.dating.match.manager;

import com.dating.match.entity.DhInteractionTask;
import com.dating.match.mapper.DhInteractionTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * dh_interaction_task 包装:批量 INSERT(generator)+ 扫表 / 硬删(executor)+ 去重查询。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DhInteractionTaskManager {

    private static final int BATCH_SIZE = 500;

    private final DhInteractionTaskMapper mapper;

    public void insert(DhInteractionTask task) {
        mapper.insert(task);
    }

    /**
     * 按 500 条分片执行 Multi-row INSERT;单批异常时降级逐条插入,避免单条坏数据连累整批。
     */
    public void insertBatch(List<DhInteractionTask> tasks) {
        if (tasks == null || tasks.isEmpty()) return;
        for (int i = 0; i < tasks.size(); i += BATCH_SIZE) {
            List<DhInteractionTask> sub = tasks.subList(i, Math.min(i + BATCH_SIZE, tasks.size()));
            try {
                mapper.insertBatch(sub);
            } catch (Exception e) {
                log.warn("dh-task insertBatch failed (size={}), fallback to single insert", sub.size(), e);
                for (DhInteractionTask t : sub) {
                    try {
                        mapper.insert(t);
                    } catch (Exception singleEx) {
                        log.warn("dh-task single insert failed from={} to={}",
                                t.getFromUserId(), t.getToUserId(), singleEx);
                    }
                }
            }
        }
    }

    public List<DhInteractionTask> scanDue(int limit) {
        return mapper.scanDue(limit);
    }

    /** 硬删任务行(executor 执行成功后)。 */
    public int deleteByIdHard(long id) {
        return mapper.deleteByIdHard(id);
    }

    /**
     * 返回入参 {@code toUserIds} 中"已有未执行 + 同 scene 任务"的 user_id 集合。
     */
    public Set<Long> findExistingToUserIdsByScene(List<Long> toUserIds, short scene) {
        if (toUserIds == null || toUserIds.isEmpty()) return Collections.emptySet();
        List<Long> hit = mapper.findExistingToUserIdsByScene(toUserIds, scene);
        return new HashSet<>(hit);
    }

    /** 积压监控:超过 5min 未消费的到期任务数。 */
    public long countOverdue() {
        return mapper.countOverdue();
    }
}

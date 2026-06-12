package com.dating.match.service;

import com.dating.common.chat.DhOpeningPort;
import com.dating.match.client.UserClient;
import com.dating.match.entity.Match;
import com.dating.match.manager.MatchManager;
import com.dating.youjianxin.proto.user.UserProfile;
import com.dating.youjianxin.proto.user.UserType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MatchService {

    private final MatchManager matchManager;
    private final UserClient userClient;
    private final DhOpeningPort dhOpeningPort;

    /**
     * 创建 match;已 matched 时直接返回已有行。BH-DH 配对时异步触发机器人开场白。
     */
    @Transactional
    public Match createMatch(long userIdA, long userIdB, String source) {
        MatchManager.Result r = matchManager.insertOrFindExisting(userIdA, userIdB, source);
        if (r.existed()) {
            return r.match();
        }
        Map<Long, UserType> userTypeMap = lookupUserTypes(List.of(userIdA, userIdB));
        UserType ta = userTypeMap.getOrDefault(userIdA, UserType.USER_TYPE_BH);
        UserType tb = userTypeMap.getOrDefault(userIdB, UserType.USER_TYPE_BH);

        long matchId = r.match().getId();
        if (ta == UserType.USER_TYPE_DH && tb == UserType.USER_TYPE_BH) {
            dhOpeningPort.triggerOpening(userIdA, userIdB, matchId);
        } else if (tb == UserType.USER_TYPE_DH && ta == UserType.USER_TYPE_BH) {
            dhOpeningPort.triggerOpening(userIdB, userIdA, matchId);
        }
        return r.match();
    }

    private Map<Long, UserType> lookupUserTypes(List<Long> userIds) {
        Map<Long, UserType> out = new HashMap<>(userIds.size());
        try {
            List<UserProfile> profiles = userClient.batchGetProfiles(userIds);
            for (UserProfile p : profiles) {
                out.put(p.getUserId(), p.getUserType());
            }
        } catch (Exception e) {
            log.warn("lookupUserTypes failed userIds={};按 BH 处理,不触发开场白", userIds, e);
        }
        return out;
    }
}

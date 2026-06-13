package com.dating.match.client;

import com.dating.youjianxin.proto.payment.SubscriptionTier;
import org.springframework.stereotype.Component;

// 支付服务已移除:订阅统一按免费档,金币扣费视为免费。
@Component
public class PaymentClient {

    public SubscriptionTier getSubscription(long userId) {
        return SubscriptionTier.SUBSCRIPTION_TIER_FREE;
    }

    public long getCoinBalance(long userId) {
        return Long.MAX_VALUE;
    }

    public long consumeCoinsIdempotent(long userId, long amount, String reason, String idempotencyKey) {
        return Long.MAX_VALUE;
    }
}

package com.dating.post.grpc;

import io.grpc.Context;

public final class UserIdServerInterceptor {

    public static final Context.Key<Long> USER_ID_CONTEXT = Context.key("currentUserId");

    private UserIdServerInterceptor() {
    }

    public static long currentUserId() {
        Long v = USER_ID_CONTEXT.get();
        return v == null ? 0L : v;
    }
}

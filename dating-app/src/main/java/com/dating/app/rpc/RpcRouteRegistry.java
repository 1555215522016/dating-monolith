package com.dating.app.rpc;

import com.dating.match.grpc.MatchGrpcService;
import com.dating.match.grpc.interceptor.UserContext;
import com.dating.post.grpc.PostGrpcService;
import com.dating.post.grpc.UserIdServerInterceptor;
import com.dating.user.grpc.UserProfileGrpcImpl;
import com.dating.user.grpc.UserRecommendationGrpcImpl;
import com.google.protobuf.Descriptors;
import com.google.protobuf.Message;
import com.google.protobuf.util.JsonFormat;
import io.grpc.Context;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class RpcRouteRegistry implements InitializingBean {

    public record Route(Object target, Method method, Class<? extends Message> requestType) {
    }

    private static final String CALLER_FIELD = "caller_user_id";

    private final UserProfileGrpcImpl userProfile;
    private final UserRecommendationGrpcImpl userRecommendation;
    private final MatchGrpcService match;
    private final PostGrpcService post;

    private final Map<String, Route> routes = new java.util.HashMap<>();

    public RpcRouteRegistry(UserProfileGrpcImpl userProfile,
                            UserRecommendationGrpcImpl userRecommendation,
                            MatchGrpcService match,
                            PostGrpcService post) {
        this.userProfile = userProfile;
        this.userRecommendation = userRecommendation;
        this.match = match;
        this.post = post;
    }

    @Override
    public void afterPropertiesSet() {
        register("user", userProfile);
        register("user", userRecommendation);
        register("match", match);
        register("post", post);
    }

    public Route find(String service, String method) {
        return routes.get(service + "." + method);
    }

    static Context withCaller(long userId) {
        return Context.current()
                .withValue(com.dating.user.grpc.interceptor.UserContext.CALLER_USER_ID, userId)
                .withValue(UserContext.CALLER_USER_ID, userId)
                .withValue(UserIdServerInterceptor.USER_ID_CONTEXT, userId);
    }

    static Message parseRequest(Route route, String json, long callerUserId) throws JsonFormatException {
        try {
            Message.Builder builder = (Message.Builder) route.requestType().getMethod("newBuilder").invoke(null);
            JsonFormat.parser().ignoringUnknownFields().merge(json == null || json.isBlank() ? "{}" : json, builder);
            Descriptors.FieldDescriptor caller = builder.getDescriptorForType().findFieldByName(CALLER_FIELD);
            if (caller != null) {
                builder.setField(caller, callerUserId);
            }
            return builder.build();
        } catch (ReflectiveOperationException | com.google.protobuf.InvalidProtocolBufferException e) {
            throw new JsonFormatException(e);
        }
    }

    public Object invoke(Route route, Message request, long callerUserId) {
        AtomicReference<Object> out = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        StreamObserver<Object> observer = new StreamObserver<>() {
            @Override
            public void onNext(Object value) {
                out.set(value);
            }

            @Override
            public void onError(Throwable t) {
                err.set(t);
            }

            @Override
            public void onCompleted() {
            }
        };
        try {
            withCaller(callerUserId).call(() -> {
                route.method().invoke(route.target(), request, observer);
                return null;
            });
        } catch (InvocationTargetException e) {
            throw unwrap(e.getCause());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        if (err.get() != null) {
            throw unwrap(err.get());
        }
        return out.get();
    }

    private void register(String prefix, Object target) {
        for (Method m : target.getClass().getMethods()) {
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 2 && Message.class.isAssignableFrom(params[0])
                    && params[1] == StreamObserver.class && m.getDeclaringClass() != Object.class) {
                @SuppressWarnings("unchecked")
                Class<? extends Message> req = (Class<? extends Message>) params[0];
                routes.put(prefix + "." + m.getName(), new Route(target, m, req));
            }
        }
    }

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        return new IllegalStateException(t);
    }

    public static final class JsonFormatException extends RuntimeException {
        JsonFormatException(Throwable cause) {
            super("invalid request body", cause);
        }
    }

    public static boolean isBizError(RuntimeException e) {
        return e instanceof StatusRuntimeException
                || e.getClass().getSimpleName().equals("BizException");
    }
}

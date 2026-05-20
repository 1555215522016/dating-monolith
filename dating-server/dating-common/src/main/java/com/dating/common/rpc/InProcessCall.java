package com.dating.common.rpc;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;

public final class InProcessCall {

    private InProcessCall() {
    }

    public static <Req, Resp> Resp unary(Req request, BiConsumer<Req, StreamObserver<Resp>> method) {
        CompletableFuture<Resp> result = new CompletableFuture<>();
        method.accept(request, new StreamObserver<>() {
            private Resp value;

            @Override
            public void onNext(Resp v) {
                value = v;
            }

            @Override
            public void onError(Throwable t) {
                result.completeExceptionally(t);
            }

            @Override
            public void onCompleted() {
                result.complete(value);
            }
        });
        try {
            return result.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Status.CANCELLED.withCause(e).asRuntimeException();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof StatusRuntimeException sre) {
                throw sre;
            }
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw Status.INTERNAL.withCause(cause).asRuntimeException();
        }
    }
}

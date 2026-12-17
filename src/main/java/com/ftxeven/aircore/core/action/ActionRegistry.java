package com.ftxeven.aircore.core.action;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public final class ActionRegistry<C extends ActionContext> {

    @FunctionalInterface
    public interface Handler<C extends ActionContext> {

        void execute(C context, String args);

        default CompletableFuture<Void> start(C context, String args) {
            execute(context, args);
            return CompletableFuture.completedFuture(null);
        }
    }

    @FunctionalInterface
    public interface AwaitedHandler<C extends ActionContext> extends Handler<C> {

        @Override
        CompletableFuture<Void> start(C context, String args);

        @Override
        default void execute(C context, String args) {
            start(context, args);
        }
    }

    private final Map<String, Handler<? super C>> handlers = new ConcurrentHashMap<>();
    private final Map<String, Handler<? super C>> confirmGates = new ConcurrentHashMap<>();

    public ActionRegistry<C> register(String key,
                                      Handler<? super C> handler) {
        handlers.put(key, handler);
        return this;
    }

    public ActionRegistry<C> registerAwaited(String key,
                                             AwaitedHandler<? super C> handler) {
        handlers.put(key, handler);
        return this;
    }

    public ActionRegistry<C> registerConfirmable(String key,
                                                 Handler<? super C> handler,
                                                 Handler<? super C> confirmGate) {
        handlers.put(key, handler);
        confirmGates.put(key, confirmGate);
        return this;
    }

    public @Nullable Handler<? super C> get(String key) {
        return handlers.get(key);
    }

    public @Nullable Handler<? super C> confirmGate(String key) {
        return confirmGates.get(key);
    }
}
package ru.pyxiion.pxdev.client;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One socket request's lifetime. The caller's socket handler cancels it when the peer closes the request stream
 * before the reply, so queued game-thread work never runs after its caller has gone and only that request's held
 * input is released.
 */
final class RequestControl {
    private final AtomicBoolean cancelled = new AtomicBoolean();

    boolean cancelled() {
        return cancelled.get();
    }

    void cancel() {
        cancelled.set(true);
    }

    void throwIfCancelled() {
        if (cancelled.get()) {
            throw Reject.rejected("request cancelled");
        }
    }
}

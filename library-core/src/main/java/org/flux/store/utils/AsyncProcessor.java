package org.flux.store.utils;

import org.flux.store.api.exceptions.AsyncNotificationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class AsyncProcessor {

    private static final Logger log = LoggerFactory.getLogger(AsyncProcessor.class);
    private static final Executor NOTIFIER = Executors.newVirtualThreadPerTaskExecutor();

    public static <T> void submitNotify(Consumer<T> fn, T state) {
        NOTIFIER.execute(() -> {
            try {
                fn.accept(state);
            } catch (Throwable throwable) {
                log.error("Could not notify subscriber", new AsyncNotificationException(throwable));
            }
        });
    }
}

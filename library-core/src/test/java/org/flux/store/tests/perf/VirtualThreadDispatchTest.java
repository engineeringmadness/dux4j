package org.flux.store.tests.perf;

import org.flux.store.main.v1.DuxStore;
import org.flux.store.tests.domain.CounterState;
import org.flux.store.utils.Utilities;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("perf")
public class VirtualThreadDispatchTest {

    private static final String ACTION_INCREMENT = "INCREMENT";
    private static final int VIRTUAL_THREADS = 200;
    private static final int DISPATCHES_PER_THREAD = 1_000;
    private static final long MAX_ALLOWED_TIME_NANOS = TimeUnit.SECONDS.toNanos(5);

    @Test
    public void virtualThreadCallersDispatchCorrectlyUnderContention() throws InterruptedException {
        DuxStore<CounterState> store = new DuxStore<>(new CounterState(), (action, state) -> {
            if (ACTION_INCREMENT.equals(action.getType())) {
                state.setCount(state.getCount() + 1);
            }
            return state;
        });

        int total = VIRTUAL_THREADS * DISPATCHES_PER_THREAD;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(VIRTUAL_THREADS);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < VIRTUAL_THREADS; i++) {
                executor.submit(() -> {
                    try {
                        start.await();
                        for (int j = 0; j < DISPATCHES_PER_THREAD; j++) {
                            store.dispatch(Utilities.actionCreator(ACTION_INCREMENT, null));
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }

            long startNanos = System.nanoTime();
            start.countDown();
            assertTrue(done.await(60, TimeUnit.SECONDS));
            long elapsed = System.nanoTime() - startNanos;

            assertEquals(total, store.getState().getCount());
            System.out.printf("Virtual-thread contention: %d VT x %d dispatches in %.3f s (%.0f ops/s)%n",
                    VIRTUAL_THREADS, DISPATCHES_PER_THREAD,
                    elapsed / 1_000_000_000.0, total / (elapsed / 1_000_000_000.0));
            assertTrue(elapsed <= MAX_ALLOWED_TIME_NANOS,
                    String.format("Virtual-thread dispatch took %.3f s, exceeding %.3f s",
                            elapsed / 1_000_000_000.0, MAX_ALLOWED_TIME_NANOS / 1_000_000_000.0));
        }
    }
}

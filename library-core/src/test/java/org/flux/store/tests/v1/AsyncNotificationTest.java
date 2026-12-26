package org.flux.store.tests.v1;

import org.flux.store.main.v1.DuxStore;
import org.flux.store.main.v1.DuxStoreBuilder;
import org.flux.store.tests.domain.CounterState;
import org.flux.store.utils.Utilities;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class AsyncNotificationTest {

    private static final String ACTION_INCREMENT = "INCREMENT";

    private DuxStoreBuilder<CounterState> baseBuilder() {
        return new DuxStoreBuilder<CounterState>()
                .setInitialState(new CounterState())
                .setReducer((action, state) -> {
                    if (ACTION_INCREMENT.equals(action.getType())) {
                        state.setCount(state.getCount() + 1);
                    }
                    return state;
                });
    }

    @Test
    public void notificationsAreSynchronousByDefault() {
        AtomicReference<Thread> listenerThread = new AtomicReference<>();

        DuxStore<CounterState> store = baseBuilder()
                .addListener(state -> listenerThread.set(Thread.currentThread()))
                .build();

        store.dispatch(Utilities.actionCreator(ACTION_INCREMENT, null));

        assertNotNull(listenerThread.get(), "Listener should run before dispatch returns");
        assertSame(Thread.currentThread(), listenerThread.get(), "Listener should run on the dispatching thread");
    }

    @Test
    public void synchronousNotificationsPreserveDispatchOrder() {
        List<Integer> observedCounts = new ArrayList<>();

        DuxStore<CounterState> store = baseBuilder()
                .addListener(state -> observedCounts.add(state.getCount()))
                .build();

        for (int i = 0; i < 5; i++) {
            store.dispatch(Utilities.actionCreator(ACTION_INCREMENT, null));
        }

        assertEquals(List.of(1, 2, 3, 4, 5), observedCounts);
    }

    @Test
    public void asyncNotificationsRunOnVirtualThreads() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Thread> listenerThread = new AtomicReference<>();

        DuxStore<CounterState> store = baseBuilder()
                .enableAsyncNotifications()
                .addListener(state -> {
                    listenerThread.set(Thread.currentThread());
                    latch.countDown();
                })
                .build();

        store.dispatch(Utilities.actionCreator(ACTION_INCREMENT, null));

        assertTrue(latch.await(5, TimeUnit.SECONDS), "Async listener should be invoked");
        assertNotNull(listenerThread.get());
        assertTrue(listenerThread.get().isVirtual(), "Async notification should run on a virtual thread");
    }
}

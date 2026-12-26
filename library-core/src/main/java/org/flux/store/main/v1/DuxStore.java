package org.flux.store.main.v1;

import org.flux.store.api.v1.Action;
import org.flux.store.api.v2.Middleware;
import org.flux.store.api.v1.Reducer;
import org.flux.store.api.v1.Store;
import org.flux.store.api.v1.State;
import org.flux.store.utils.AsyncProcessor;
import org.flux.store.utils.TimeTravel;
import org.flux.store.utils.Utilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

@SuppressWarnings("rawtypes")
public class DuxStore<T extends State> implements Store<T> {

    private static final Logger log = LoggerFactory.getLogger(DuxStore.class);

    private final ReentrantLock lock = new ReentrantLock();
    private Reducer<T> reducer;
    private TimeTravel<T> timeTravel = new TimeTravel<>();
    private T state;
    public List<Consumer<T>> listeners = new ArrayList<>();
    private Middleware<T> middleware;
    private boolean asyncNotifications;

    public DuxStore(T initialState, Reducer<T> reducer) {
        this.state = initialState;
        this.reducer = reducer;
        this.timeTravel.recordChange(new Action<>(Utilities.INITIAL_ACTION, initialState), initialState);
    }

    public DuxStore(DuxStoreBuilder<T> builder) {
        this.state = builder.getInitialState();
        this.reducer = builder.getReducer();
        this.listeners = builder.listeners;
        this.middleware = builder.getMiddleware();
        this.asyncNotifications = Boolean.TRUE.equals(builder.getAsyncNotifications());
        this.timeTravel.recordChange(new Action<>(Utilities.INITIAL_ACTION, builder.getInitialState()), builder.getInitialState());
    }

    public DuxStore(T initialState, Reducer<T> reducer, Middleware<T> middleware) {
        this(initialState, reducer);
        this.middleware = middleware;
    }

    @Override
    public void subscribe(Consumer<T> fn) {
        this.listeners.add(fn);
    }

    @Override
    public void dispatch(Action action) {
        if(middleware != null) {
            middleware.run(this, this::dispatchInternal, action);
        } else {
            dispatchInternal(action);
        }
    }

    private void dispatchInternal(Action action) {
        lock.lock();
        try {
            T newState = reducer.reduce(action, (T) state.clone());
            if (newState.hasChanged(state)) {
                this.state = newState;
                this.timeTravel.recordChange(action, newState);
                this.notifyListeners();
            }
        } finally {
            lock.unlock();
        }
    }

    private void dispatchNoNotify(Action action) {
        lock.lock();
        try {
            if(action.getType().equalsIgnoreCase(Utilities.INITIAL_ACTION)) {
                // Ignore action
            } else if(action.getType().equalsIgnoreCase(Utilities.RESTORE_ACTION)) {
                this.state = (T) action.getPayload();
            } else {
                T newState = reducer.reduce(action, (T) state.clone());
                this.state = newState;
            }
        } finally {
            lock.unlock();
        }
    }

    private void dispatchTimeTravel(Action action) {
        if(middleware != null) {
            middleware.run(this, this::dispatchNoNotify, action);
        } else {
            dispatchNoNotify(action);
        }
    }

    @Override
    public T getState() {
        lock.lock();
        try {
            return this.state;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void replaceReducer(Reducer<T> newReducer) {
        this.reducer = newReducer;
    }

    private void notifyListeners() {
        for (Consumer<T> listener : this.listeners) {
            if (asyncNotifications) {
                AsyncProcessor.submitNotify(listener, this.state);
            } else {
                try {
                    listener.accept(this.state);
                } catch (RuntimeException e) {
                    log.error("Could not notify subscriber", e);
                }
            }
        }
    }

    public void goBack() {
        lock.lock();
        try {
            this.timeTravel.goBack();
            this.state = this.timeTravel.getSnapshot();
            List<Action> actionsToRecreateState = this.timeTravel.getActionToRecreate();
            for (Action action: actionsToRecreateState) {
                dispatchTimeTravel(action);
            }
            this.notifyListeners();
        } finally {
            lock.unlock();
        }
    }

    public void goForward() {
        lock.lock();
        try {
            this.timeTravel.goForward();
            Action latestAction = this.timeTravel.getLatestAction();
            T newState = reducer.reduce(latestAction, (T) state.clone());
            this.state = newState;
            this.notifyListeners();
        } finally {
            lock.unlock();
        }
    }

    public List<String> getActionHistory() {
        lock.lock();
        try {
            return this.timeTravel.getFullActionHistory();
        } finally {
            lock.unlock();
        }
    }
}

# Dux4j

![workflow](https://github.com/engineeringmadness/dux4j/actions/workflows/ci-build.yml/badge.svg)
![workflow](https://github.com/engineeringmadness/dux4j/actions/workflows/maven-publish.yml/badge.svg)

Redux-like unidirectional state management for Java.

<img width="250" height="250" alt="Dux" src="https://github.com/user-attachments/assets/df1c4b4c-476a-4274-a2d7-5497c57f4275" />

## Why Dux4j

The idea came about after watching Facebook's Talk on Flux Architecture and interviews with Dan Abramov, and wondering why this pattern did not exist in Java. Dux4j implements the same unidirectional data-flow model for Java applications.

Key features:

1. Simple Redux-style unidirectional application store
2. Reducers, subscribers, actions, action creators, and middleware
3. Three ways to build a store: explicit slices (v2), reflection-based auto-discovery (v3), and the original store API (v1)
4. Time travel debugging with checkpointed state snapshots
5. Thread-safe dispatch, state access, and time travel backed by `ReentrantLock`
6. Java 21 virtual threads for optional asynchronous subscriber notifications
7. Persistence via subscribers (see the Spring Boot starter example)

## Requirements

- Java 21+
- Maven 3.x

## Installation

Add the library as a Maven dependency:

```xml
<dependency>
    <groupId>dev.engineeringmadness</groupId>
    <artifactId>dux4j</artifactId>
    <version>3.6.0</version>
</dependency>
```

## Repository modules

| Module | Description |
| --- | --- |
| `library-core` | The Dux4j library: store, slices, reflection builder, utilities, and tests |
| `spring-boot-starter` | Example Spring Boot REST application that embeds Dux4j with SQLite persistence |

## Core concepts

### State

Application state is a POJO implementing `org.flux.store.api.v1.State`. `State` extends `Diffable<State>`, `Cloneable`, and `Serializable`, and requires a `clone()` method.

```java
import lombok.AllArgsConstructor;
import lombok.Data;
import org.flux.store.api.v1.State;

@Data
@AllArgsConstructor
public class UserProfile implements State {
    private String name;
    private String email;

    @Override
    public UserProfile clone() {
        try {
            return (UserProfile) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new RuntimeException(e);
        }
    }
}
```

How state handling works:

- **Cloning**: On every dispatch the store passes a clone of the current state to the reducer. `Object.clone()` is a shallow copy; if your state contains nested mutable objects or collections, implement a deep clone so snapshots are not mutated in place.
- **Change detection**: After the reducer returns, the store calls `newState.hasChanged(state)` and only commits the state, records history, and notifies subscribers when something actually changed.
- **Fast change detection**: If your state class overrides `equals` (for example with Lombok `@Data` or `@EqualsAndHashCode`), `hasChanged` uses `Objects.equals`. Otherwise it falls back to a reflection-based `diff`. Overriding `equals` gives the fast path, but it must include every field that matters — a partial `equals` can cause real changes to be treated as no-ops.

### Actions

An `Action<T>` is an immutable `{ type, payload }` pair. `type` is a string identifying the event; `payload` carries the data for the reducer.

```java
import org.flux.store.api.v1.Action;
import org.flux.store.utils.Utilities;

Action<String> action = new Action<>("SET_EMAIL", "hello@gmail.com");

// Convenience factory
Action<String> action2 = Utilities.actionCreator("SET_EMAIL", "hello@gmail.com");
```

With a Slice you rarely create actions directly — `slice.getAction(type)` returns a `Consumer` that builds and dispatches the action for you.

Dux4j has no built-in Thunk type. Run side effects in **middleware** (before the reducer) or **subscribers** (after the state changes).

### Reducers

A reducer is a function `(Action action, T state) -> T state`. It receives the cloned state, applies the change for the action type, and returns the state.

```java
import org.flux.store.api.v1.Reducer;

Reducer<UserProfile> reducer = (action, state) -> {
    switch (action.getType()) {
        case "SET_EMAIL" -> state.setEmail(action.getPayload().toString());
        case "SET_NAME" -> state.setName(action.getPayload().toString());
    }
    return state;
};
```

Rules:

- Always return the state; forgetting the `return` leaves the store with `null`.
- Reducers should be deterministic and ideally idempotent, because time travel replays recorded actions through the reducer.
- `Reducer<T>` takes a raw `Action`; access the payload with `getPayload()` and cast or convert as needed.

### Subscribers

Subscribers are `Consumer<T>` callbacks invoked with the new state whenever a dispatch changes the state.

```java
store.subscribe(state -> System.out.println("State changed: " + state));
```

Delivery behavior:

- **Synchronous by default**: subscribers run on the dispatching thread, in registration order, before `dispatch` returns. This preserves notification ordering relative to dispatches. A subscriber that throws a `RuntimeException` is caught and logged so other subscribers and the store are unaffected.
- **Asynchronous opt-in**: `DuxStoreBuilder.enableAsyncNotifications()` delivers notifications on Java 21 virtual threads (`AsyncProcessor`), so blocking subscribers do not occupy a shared platform thread pool. Ordering is not guaranteed in async mode, and exceptions are logged wrapped in `AsyncNotificationException`.
- **Slice builders** (`DuxSliceBuilder`, `ReflectionDuxSliceBuilder`) currently always use synchronous notifications.
- Subscribers are only notified when the state actually changed.

### Middleware

Middleware intercepts actions before they reach the reducer:

```java
import org.flux.store.api.v2.Middleware;

Middleware<UserProfile> middleware = (store, next, action) -> {
    System.out.println("Dispatching: " + action.getType());
    next.accept(action);
};
```

A middleware can inspect, log, transform, or replace the action, then call `next.accept(...)` to continue, or omit the call to drop the action.

**Footgun**: With a single middleware, every code path that should let the action through must call `next.accept(...)`, otherwise the action silently never reaches the dispatcher.

Stores and slices accept a single middleware. Chain several with `Utilities.compose(...)`.

```java
import org.flux.store.utils.Utilities;

Middleware<UserProfile> loggingMiddleware = (store, next, action) -> {
    System.out.println("Dispatching: " + action.getType());
    next.accept(action);
};

Middleware<UserProfile> transformMiddleware = (store, next, action) -> {
    if ("Tom Marvolo Riddle".equals(action.getPayload().toString())) {
        next.accept(Utilities.actionCreator(action.getType(), "Lord Voldemort"));
    } else {
        next.accept(action);
    }
};

Middleware<UserProfile> pipeline = Utilities.compose(loggingMiddleware, transformMiddleware);
```

`Utilities.compose` caveats:

- Each middleware's `next` captures the (possibly transformed) action for the next stage; the last middleware's `next` is the real store dispatch.
- Every middleware in the array runs in sequence regardless of whether an earlier stage called `next`. Only the final middleware's `next` actually reaches the store.
- Always call `next.accept(...)` in the final middleware, and do not expect an earlier stage to short-circuit the rest of a composed pipeline.
- `Utilities.compose()` with no middlewares is a no-op that never dispatches.

Middleware also runs during time-travel replay (`goBack`), so middleware should tolerate replaying recorded actions.

## 1. Dux Slice API (v2, recommended default)

The Slice API wraps a `DuxStore` with per-action-type mini-reducers. It is best for per-user / per-session state where you want explicit control over which reducers handle which action types.

`Slice<T>` exposes:

```java
public interface Slice<T extends State> {
    T getState();
    Consumer getAction(String type) throws InvalidActionException;
    void goBack();
    void goForward();
}
```

Build a slice with `DuxSliceBuilder`:

```java
import org.flux.store.api.exceptions.InvalidActionException;
import org.flux.store.api.v2.Slice;
import org.flux.store.main.v2.DuxSliceBuilder;

import java.util.function.Consumer;

Slice<UserProfile> slice = new DuxSliceBuilder<UserProfile>()
        .setInitialState(new UserProfile("Karan Gupta", "karan@hello.com"))
        .addReducer("setEmail", (action, state) -> {
            state.setEmail(action.getPayload().toString());
            return state;
        })
        .addReducer("setName", (action, state) -> {
            state.setName(action.getPayload().toString());
            return state;
        })
        .setMiddleware(pipeline)                              // optional
        .addSubscriber(state -> System.out.println(state))    // optional, repeatable
        .build();

try {
    Consumer setName = slice.getAction("setName");
    setName.accept("Manoj Gupta");          // dispatches a setName action
    setName.accept("Sandeep Rajwar");       // the returned Consumer is reusable
} catch (InvalidActionException e) {
    // requested action type has no registered reducer
}

System.out.println(slice.getState().getName());
```

`DuxSliceBuilder` methods:

| Method | Purpose |
| --- | --- |
| `setInitialState(T initialState)` | Set the initial state of the slice (required). |
| `addReducer(String type, Reducer<T> reducer)` | Register the reducer for an action type. Register one per action type. |
| `addSubscriber(Consumer<T> subscriber)` | Add a subscriber callback (optional, repeatable). |
| `setMiddleware(Middleware<T> middleware)` | Attach a middleware; chain several with `Utilities.compose` (optional). |
| `build()` | Returns a `DuxSlice<T>` (which implements `Slice<T>`). |

Behavior notes:

- **Type safety**: `getAction(type)` validates the action type against the registered reducer types and throws the checked `InvalidActionException` when no reducer is registered. Action type names passed to `getAction` must match the registered key exactly (case-sensitive).
- Reducer lookup inside the slice normalizes action types to lowercase, so registered types that differ only by case are not distinguished.
- Re-registering the same action type overwrites the previous reducer in the builder map.
- `goBack()` / `goForward()` delegate to the underlying store's time-travel implementation.

## 2. Auto Reflection API (v3)

The Reflection API is inspired by Spring component scanning. Reducers live as standalone classes annotated with `@AutoStore`, and `ReflectionDuxSliceBuilder` discovers and wires them from a base package. It is best for application-global state.

### Define reducer blocks

Each reducer class must:

1. Implement `ReducerBlock<T>` (extends `Reducer<T>` and adds `String getType()`).
2. Be annotated with `@AutoStore`.
3. Have a public no-arg constructor (it is instantiated via reflection).

```java
import org.flux.store.api.v1.Action;
import org.flux.store.api.v3.AutoStore;
import org.flux.store.api.v3.ReducerBlock;

@AutoStore
public class SetNameReducer implements ReducerBlock<UserProfile> {
    @Override
    public String getType() {
        return "setName";
    }

    @Override
    public UserProfile reduce(Action action, UserProfile state) {
        state.setName(action.getPayload().toString());
        return state;
    }
}

@AutoStore
public class SetEmailReducer implements ReducerBlock<UserProfile> {
    @Override
    public String getType() {
        return "setEmail";
    }

    @Override
    public UserProfile reduce(Action action, UserProfile state) {
        state.setEmail(action.getPayload().toString());
        return state;
    }
}
```

### Build and use the slice

```java
import org.flux.store.api.v2.Slice;
import org.flux.store.main.v3.ReflectionDuxSliceBuilder;

Slice<UserProfile> slice = new ReflectionDuxSliceBuilder<UserProfile>()
        .setInitialState(new UserProfile("Karan Gupta", "karan@hello.com"))
        .setBasePackage("com.example.app.reducers")
        .setMiddleware(pipeline)                              // optional
        .addSubscriber(state -> System.out.println(state))    // optional, repeatable
        .build();

slice.getAction("setName").accept("Manoj Gupta");
System.out.println(slice.getState().getName());  // Manoj Gupta
```

`ReflectionDuxSliceBuilder` methods:

| Method | Purpose |
| --- | --- |
| `setInitialState(T initialState)` | Set the initial state of the slice (required). |
| `setBasePackage(String basePackage)` | Root package to scan for `@AutoStore` reducer blocks (required). |
| `addSubscriber(Consumer<T> subscriber)` | Add a subscriber callback (optional, repeatable). |
| `setMiddleware(Middleware<T> middleware)` | Attach a middleware (optional). |
| `build()` | Discovers `@AutoStore` `ReducerBlock` classes and assembles a `DuxSlice<T>`. |

Reflection gotchas:

- **`@AutoStore` is a marker annotation with no arguments.** There is no named-store or multi-store support; all discovered reducers are wired into one slice. Older examples showing `@AutoStore("MyStore")` or `.setStoreName(...)` do not exist in the current API.
- **Duplicate types collide.** Reducers are keyed by `getType()`. Two blocks in the scanned package returning the same type collide, and scan order decides the winner silently. Keep `getType()` values unique and keep `basePackage` narrow.
- **No-arg constructor required.** Instantiation failure throws a `RuntimeException` at build time.
- **`setBasePackage` is required.** Building without it throws a `RuntimeException`.
- **Scan cost.** Classpath scanning costs time; scope the base package to only the packages containing your reducers.
- Action type names passed to `getAction` must match the registered `getType()` values exactly.

## 3. Original Store API (v1)

The original `DuxStore` pairs a single reducer with an initial state. Use it when you want one reducer function, direct `Action` dispatch, `replaceReducer`, or `DuxStoreBuilder` options such as async notifications.

### Constructing a store

```java
import org.flux.store.api.v1.Action;
import org.flux.store.main.v1.DuxStore;

UserProfile initialState = new UserProfile("Karan Gupta", "karan@hello.com");
DuxStore<UserProfile> store = new DuxStore<>(initialState, reducer);

// Or with middleware
DuxStore<UserProfile> storeWithMiddleware = new DuxStore<>(initialState, reducer, middleware);
```

`DuxStore` implements `Store<T>`:

| Method | Purpose |
| --- | --- |
| `void dispatch(Action action)` | Dispatch an action through middleware (if any) and the reducer. |
| `T getState()` | Return the current state (locked). |
| `void subscribe(Consumer<T> fn)` | Register a subscriber. |
| `void replaceReducer(Reducer<T> newReducer)` | Replace the store's reducer. |
| `void goBack()` | Move one step back in history. |
| `void goForward()` | Move one step forward in history. |
| `List<String> getActionHistory()` | Return action types from initialization up to the current history index. |

### Dispatching actions

```java
Action<String> action = new Action<>("SET_EMAIL", "hello@gmail.com");
store.dispatch(action);
```

### Building with `DuxStoreBuilder`

```java
import org.flux.store.main.v1.DuxStore;
import org.flux.store.main.v1.DuxStoreBuilder;

DuxStore<UserProfile> store = new DuxStoreBuilder<UserProfile>()
        .setInitialState(initialState)
        .setReducer(reducer)
        .addListener(state -> System.out.println("State changed: " + state))
        .setMiddleware(middleware)             // optional
        .enableAsyncNotifications()            // optional; default is synchronous
        .build();
```

`DuxStoreBuilder` methods:

| Method | Purpose |
| --- | --- |
| `setInitialState(T initialState)` | Set the initial state (required). |
| `setReducer(Reducer<T> reducer)` | Set the reducer (required). |
| `addListener(Consumer<T> listener)` | Add a subscriber callback (optional, repeatable). |
| `setMiddleware(Middleware<T> middleware)` | Attach a single middleware (optional). |
| `enableAsyncNotifications()` | Deliver subscriber notifications on virtual threads (optional; disabled by default). |
| `build()` | Returns a `DuxStore<T>`. |

### Replacing the reducer

```java
store.replaceReducer((action, state) -> state);
```

### Combining multiple reducers

`DuxStore` accepts one reducer. Use `Utilities.combineReducer(...)` to run several reducers in order and return a single combined reducer:

```java
import org.flux.store.api.v1.Reducer;
import org.flux.store.utils.Utilities;

Reducer<UserProfile> emailReducer = (action, state) -> {
    if ("SET_EMAIL".equals(action.getType())) {
        state.setEmail(action.getPayload().toString());
    }
    return state;
};

Reducer<UserProfile> nameReducer = (action, state) -> {
    if ("SET_NAME".equals(action.getType())) {
        state.setName(action.getPayload().toString());
    }
    return state;
};

Reducer<UserProfile> combined = Utilities.combineReducer(emailReducer, nameReducer);
DuxStore<UserProfile> store = new DuxStore<>(initialState, combined);
```

## Time travel

Both `DuxStore` and `Slice` support moving backward and forward through state history.

```java
store.goBack();
store.goBack();
store.goForward();

List<String> history = store.getActionHistory();
```

How it works:

- The initial state is recorded as the `STORE_INITIALIZATION` action at index 0.
- Only actions that actually change state are recorded.
- A checkpoint snapshot is captured every 10 recorded changes (`TimeTravel.snapshotThreshold = 10`).
- At most 100 checkpoint snapshots are retained (`TimeTravel.snapshotNumberLimit = 100`). When the limit is exceeded, the oldest 10 snapshots are evicted.
- Going back reconstructs state from the nearest retained checkpoint by replaying the actions after it through middleware and the reducer, then notifies subscribers once.
- Moving forward applies the next recorded action and notifies subscribers.
- Attempting to move back past the oldest retained snapshot throws `TimeTravelExceededException`.

Because time travel replays actions, reducers should be deterministic. Middleware also runs during replay.

## Utilities

`org.flux.store.utils.Utilities` provides Redux-inspired helpers:

| Utility | Purpose |
| --- | --- |
| `actionCreator(String type, T payload)` | Creates an `Action<T>`. |
| `combineReducer(Reducer<T>... reducers)` | Runs reducers in order, threading the state through each. With no reducers, returns the input state unchanged. |
| `compose(Middleware<T>... middlewares)` | Combines middleware into one. See the compose caveats in the Middleware section. |

Constants:

| Constant | Value |
| --- | --- |
| `Utilities.INITIAL_ACTION` | `"STORE_INITIALIZATION"` — recorded as the first history entry |
| `Utilities.RESTORE_ACTION` | `"RESTORE_STATE"` — internal action type used during state restoration |

## Threading and performance

- `DuxStore` guards dispatch, state reads, time travel, and history access with a `ReentrantLock`. This avoids virtual-thread carrier pinning that can occur with `synchronized` on Java 21.
- Subscriber notifications are synchronous by default; `DuxStoreBuilder.enableAsyncNotifications()` switches them to virtual threads.
- State change detection uses `equals` when overridden (fast path) and reflection diffing otherwise. Override `equals`/`hashCode` (for example with Lombok `@Data`) for the fast path.
- Slice reducer lookup uses a lowercased `Map` for O(1) lookup and a `Set` for action validation.
- Blocking subscribers should use async notifications on the v1 store builder.

See [Performance](library-core/agent-docs/Performance.md) for Java 21 optimization details and benchmark numbers.

## Exceptions

| Exception | Extends | When |
| --- | --- | --- |
| `org.flux.store.api.exceptions.InvalidActionException` | `Exception` (checked) | `Slice.getAction(type)` called with a type that has no registered reducer. |
| `org.flux.store.api.exceptions.TimeTravelExceededException` | `RuntimeException` | `goBack()` targets history whose snapshot has been evicted. |
| `org.flux.store.api.exceptions.AsyncNotificationException` | `Exception` (checked) | Wraps subscriber failures logged by `AsyncProcessor` in async notification mode. |

Reflection builder failures (missing base package, reducer with no no-arg constructor) throw `RuntimeException`.

## Spring Boot starter example

The `spring-boot-starter` module demonstrates Dux4j inside a Spring Boot REST API: a `DuxSlice` holds bookstore state, reducers handle `addBook`, `removeBook`, and `addRating`, and a subscriber syncs state to SQLite.

```bash
# from the repository root
mvn install -DskipTests

cd spring-boot-starter
mvn spring-boot:run
```

The app starts on `http://localhost:8080`. See [spring-boot-starter/README.md](spring-boot-starter/README.md) for the API and architecture.

## Building and testing

```bash
# Functional and reliability tests
mvn test

# Performance tests
mvn test -Pperf
```

The reactor builds both `library-core` and `spring-boot-starter`.

## Documentation

Additional documentation lives in `library-core/agent-docs/`:

- [Home](library-core/agent-docs/Home.md) — terminology and overview
- [Dux Store API](library-core/agent-docs/Dux-Store-API.md) — v1 store API
- [Dux Slice API](library-core/agent-docs/Dux-Slice.md) — v2 slice API
- [Middleware](library-core/agent-docs/Dux-Store-Middleware.md) — middleware and composition
- [Utilities](library-core/agent-docs/Dux-Utilities.md) — action creators, `combineReducer`, `compose`
- [Time Travel Debugging](library-core/agent-docs/Time-Travel-Debugging.md) — time-travel behavior
- [Performance](library-core/agent-docs/Performance.md) — Java 21 optimizations and benchmarks

## License

GNU General Public License v2. See [LICENSE](LICENSE).

---
name: dux4j
description: Build state-managed Java applications using the Dux4J library (a Redux/Flux-style store for Java). Use this skill whenever the user wants to create a store, define state, write reducers, add middleware, or attach subscribers with Dux4J — including any mention of "dux4j", "DuxStore", "DuxStoreBuilder", "DuxSlice", "DuxSliceBuilder", "ReflectionDuxSliceBuilder", "ReducerBlock", "@AutoStore", or Redux-style state management in Java. Trigger even when the user does not name the library explicitly but is asking for centralized/app state management, a Redux-like store, slices, or unidirectional data flow in a Java project.
---

# Dux4J — Redux-style state management for Java

Dux4J is a Java port of Redux/Flux. State lives in a single store; you change it by dispatching actions through reducer functions, and you observe changes via subscribers. This skill covers the three APIs in the library:

- **Approach 1 — Dux Slice API (`DuxSliceBuilder`)**: explicit, code-driven reducer wiring. Best for per-session / per-client state and the recommended default.
- **Approach 2 — Auto Reflection API (`ReflectionDuxSliceBuilder`)**: classpath-scanned reducers. Best for application-global state or modularized reducer logic.
- **Approach 3 — Original Store API (`DuxStore` / `DuxStoreBuilder`)**: one reducer per store. Use when you need direct `Action` dispatch, `replaceReducer`, or the async notification toggle.

Approaches 1 and 2 both produce a `Slice<T>` (runtime type `DuxSlice<T>`) and share dispatch, middleware, subscribers, and time travel. The v1 store also supports all of these plus `getActionHistory()` and `enableAsyncNotifications()`.

Dux4J has no built-in Thunk type. Run side effects in middleware or subscribers.

## Maven dependency

Dux4J requires Java 21+.

```xml
<dependency>
    <groupId>dev.engineeringmadness</groupId>
    <artifactId>dux4j</artifactId>
    <version>3.6.0</version>
</dependency>
```

## Core concepts (shared by all APIs)

These building blocks are identical regardless of which API you choose. Understanding them once makes everything else clear.

### State

State is a POJO implementing `org.flux.store.api.v1.State`. The interface extends `Diffable<State>`, `Cloneable`, and `Serializable`, and requires a `clone()` method because the store clones the current state before handing it to a reducer. This protects live state from direct-mutation surprises and makes time-travel (undo/redo) possible.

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

Why `clone()` and change detection matter:

- The reducer receives a clone of the state, mutates it, and returns it. `Object.clone()` is shallow — deep-copy nested mutable objects/collections in `clone()` if your state owns them.
- The store calls `newState.hasChanged(state)` before committing state, recording history, or notifying subscribers. It only commits and notifies if something actually changed.
- If the state class overrides `equals` (for example Lombok `@Data` or `@EqualsAndHashCode`), `hasChanged` uses `Objects.equals` as a fast path. Otherwise it falls back to reflection-based `diff` via Apache Commons.
- An `equals` that leaves out mutable state fields causes real changes to be treated as no-ops. Keep `equals` in sync with all state fields, or omit it and accept the slower diff path.

### Actions

An `Action<T>` is an immutable `{ type, payload }` pair. `type` is a string naming the event; `payload` carries the data the reducer needs. With a Slice you rarely construct actions by hand — `slice.getAction(type)` returns a `Consumer` that builds and dispatches the action for you.

```java
import org.flux.store.api.v1.Action;
import org.flux.store.utils.Utilities;

Action<String> action = new Action<>("setName", "Karan Gupta");
Action<String> same = Utilities.actionCreator("setName", "Karan Gupta");
```

### Reducers

A reducer is a function `(Action action, T state) -> T state`. Based on the action's type, it updates the relevant fields on the (cloned) state and returns it.

```java
import org.flux.store.api.v1.Reducer;

Reducer<UserProfile> setNameReducer = (action, state) -> {
    state.setName(action.getPayload().toString());
    return state;
};
```

- Reducers **must return the state** — forgetting the `return` leaves the store holding `null`.
- Reducers should be deterministic and preferably idempotent, because time travel replays recorded actions through them.
- `Reducer` takes a raw `Action`; access payloads with `getPayload().toString()` or a cast/conversion.

### Dispatching via a Slice

Both slice builders produce a `Slice<T>`, which exposes:

- `T getState()` — current state (locked access).
- `Consumer getAction(String type)` — returns a reusable action dispatcher. Calling `.accept(payload)` builds and dispatches the action.
- `void goBack()` / `void goForward()` — time travel over recorded state changes.

```java
Consumer setName = slice.getAction("setName");
setName.accept("Manoj Gupta");       // dispatches a setName action
setName.accept("Sandeep Rajwar");    // reusable

slice.getAction("updateEmail");      // throws InvalidActionException — no such reducer
```

`getAction` is type-safe: requesting an action type with no registered reducer throws the checked `InvalidActionException`. The type must match the registered key exactly (case-sensitive). Internally the slice normalizes types to lowercase for reducer lookup, so types differing only by case are not distinguished.

### Subscribers

A subscriber is a `Consumer<T>` receiving the new state whenever a dispatch actually changes state.

- **Synchronous by default**: subscribers run on the dispatching thread, in registration order, before `dispatch` returns. Ordering relative to dispatches is preserved. A `RuntimeException` thrown by one subscriber is caught and logged; other subscribers and the store continue.
- **Async opt-in (v1 only)**: `DuxStoreBuilder.enableAsyncNotifications()` runs each notification on a Java 21 virtual thread (`AsyncProcessor`). Ordering is not guaranteed and exceptions are logged wrapped in `AsyncNotificationException`.
- **Slice builders always notify synchronously** — `DuxSliceBuilder` and `ReflectionDuxSliceBuilder` have no async toggle.
- Subscribers are not called for no-op dispatches where state did not change.

### Middleware

Middleware intercepts actions before they reach the reducer. The signature is:

```java
void run(Store<T> store, Consumer<Action> next, Action action)
```

A middleware can inspect, log, transform, or replace the action, then call `next.accept(action)` to continue — or omit the call to short-circuit (reject the action). **Footgun: with a single middleware, every code path that should let the action through must call `next.accept(...)`**, otherwise the action silently never reaches the store.

```java
import org.flux.store.api.v2.Middleware;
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

Stores and slices accept one middleware; use `Utilities.compose(...)` to chain several. Compose caveats:

- Each middleware's `next` captures the (possibly transformed) action for the next stage; only the last middleware's `next` is the real store dispatch.
- Every middleware in the array runs in sequence regardless of whether an earlier stage called `next`, so an earlier stage skipping `next` does not short-circuit later stages.
- Always call `next.accept(...)` in the final middleware; `Utilities.compose()` with zero middlewares never dispatches anything.
- Middleware also runs during time-travel replay (`goBack`).

### Utilities

`org.flux.store.utils.Utilities`:

- `actionCreator(type, payload)` — creates an `Action<T>`.
- `combineReducer(reducers...)` — runs reducers in order, threading state through each; with no reducers returns the input state unchanged.
- `compose(middlewares...)` — combines middleware; see caveats above.

Constants: `Utilities.INITIAL_ACTION` (`"STORE_INITIALIZATION"`) is the first recorded history entry; `Utilities.RESTORE_ACTION` (`"RESTORE_STATE"`) is internal.

---

## Approach 1 — Dux Slice API (explicit wiring)

Best for per-client / per-session state where you want full control over which reducers handle which action types. This is the recommended default.

Use `DuxSliceBuilder` to assemble the slice. Each reducer is registered with `addReducer(actionType, reducer)`.

```java
import org.flux.store.api.v2.Slice;
import org.flux.store.main.v2.DuxSliceBuilder;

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
```

`DuxSliceBuilder` methods:

| Method | Purpose |
| --- | --- |
| `setInitialState(T)` | Seed state (required). |
| `addReducer(String type, Reducer<T>)` | Register a reducer for an action type. Call once per action type; re-registering the same key overwrites. |
| `setMiddleware(Middleware<T>)` | Single middleware (optional). Compose multiple with `Utilities.compose`. |
| `addSubscriber(Consumer<T>)` | Add a subscriber (optional, repeatable). |
| `build()` | Returns a `DuxSlice<T>` implementing `Slice<T>`. |

`build()` returns `DuxSlice<T>` (assignable to `Slice<T>`). Consumption:

```java
Consumer setEmail = slice.getAction("setEmail");
setEmail.accept("manoj@hello.com");
System.out.println(slice.getState().getEmail());  // manoj@hello.com
```

## Approach 2 — Auto Reflection API (classpath-scanned reducers)

Best for application-wide / global state where reducers are organized as standalone classes and you want to avoid hand-wiring a big builder. Inspired by Spring's component scanning.

Instead of `addReducer`, each reducer goes in its own class that:

1. Implements `ReducerBlock<T>` — which extends `Reducer<T>` and adds `String getType()` (the action type it handles).
2. Is annotated with `@AutoStore` (a marker annotation).
3. Has a public no-arg constructor (the builder instantiates it via reflection).

```java
import org.flux.store.api.v1.Action;
import org.flux.store.api.v3.AutoStore;
import org.flux.store.api.v3.ReducerBlock;

@AutoStore
public class SetNameReducer implements ReducerBlock<UserProfile> {
    @Override
    public String getType() { return "setName"; }

    @Override
    public UserProfile reduce(Action action, UserProfile state) {
        state.setName(action.getPayload().toString());
        return state;
    }
}

@AutoStore
public class SetEmailReducer implements ReducerBlock<UserProfile> {
    @Override
    public String getType() { return "setEmail"; }

    @Override
    public UserProfile reduce(Action action, UserProfile state) {
        state.setEmail(action.getPayload().toString());
        return state;
    }
}
```

Then build with `ReflectionDuxSliceBuilder`, pointing it at the package to scan:

```java
import org.flux.store.main.v3.ReflectionDuxSliceBuilder;

Slice<UserProfile> slice = new ReflectionDuxSliceBuilder<UserProfile>()
        .setInitialState(new UserProfile("Karan Gupta", "karan@hello.com"))
        .setBasePackage("com.myapp.reducers")
        .setMiddleware(pipeline)                              // optional
        .addSubscriber(state -> System.out.println(state))    // optional
        .build();
```

`ReflectionDuxSliceBuilder` methods:

| Method | Purpose |
| --- | --- |
| `setInitialState(T)` | Seed state (required). |
| `setBasePackage(String)` | Root package to scan for `@AutoStore` `ReducerBlock`s (required). |
| `setMiddleware(Middleware<T>)` | Single middleware (optional). Compose multiple with `Utilities.compose`. |
| `addSubscriber(Consumer<T>)` | Add a subscriber (optional, repeatable). |
| `build()` | Discovers reducers via reflection, then assembles the same `DuxSlice<T>` as the v2 builder. |

Dispatching and reading state is identical to Approach 1:

```java
Consumer setName = slice.getAction("setName");
setName.accept("Manoj Gupta");
```

### Reflection gotchas

- **Collision on duplicate types.** Reducers are keyed by `getType()` into a map. Two `ReducerBlock`s returning the same type string in the scanned package collide — one silently wins (scan order is undefined). Give each a distinct `getType()`, or scope `setBasePackage` to a narrower package containing only the reducers you want.
- **No-arg constructor required.** The builder calls `clazz.getDeclaredConstructor().newInstance()`. A reducer with constructor parameters throws a `RuntimeException` at build time.
- **`@AutoStore` is a bare marker.** Despite older docs showing `@AutoStore("MyStore")` or `.setStoreName(...)`, the annotation takes no arguments in the current codebase and there is no multi-store / named-store support. All discovered reducers go into one store.
- **`setBasePackage` is required.** Building without it throws a `RuntimeException`.
- **Scan cost.** Reflection scans the classpath, so keep the base package as narrow as possible for faster builds and to avoid accidental collisions.

---

## Approach 3 — Original Store API (v1)

Use `DuxStore` when you want one reducer function, direct `Action` dispatch, `replaceReducer`, `getActionHistory()`, or async notifications.

```java
import org.flux.store.api.v1.Action;
import org.flux.store.api.v1.Reducer;
import org.flux.store.main.v1.DuxStore;
import org.flux.store.main.v1.DuxStoreBuilder;
import org.flux.store.utils.Utilities;

Reducer<UserProfile> reducer = (action, state) -> {
    switch (action.getType()) {
        case "SET_EMAIL" -> state.setEmail(action.getPayload().toString());
        case "SET_NAME" -> state.setName(action.getPayload().toString());
    }
    return state;
};

UserProfile initialState = new UserProfile("Karan Gupta", "karan@hello.com");

// Simple constructor
DuxStore<UserProfile> store = new DuxStore<>(initialState, reducer);

// Or with middleware
DuxStore<UserProfile> withMiddleware = new DuxStore<>(initialState, reducer, pipeline);

// Or with the builder (supports listeners and async notifications)
DuxStore<UserProfile> built = new DuxStoreBuilder<UserProfile>()
        .setInitialState(initialState)
        .setReducer(reducer)
        .addListener(state -> System.out.println("State changed: " + state))
        .setMiddleware(pipeline)             // optional
        .enableAsyncNotifications()          // optional; default synchronous
        .build();

store.subscribe(state -> System.out.println(state));
store.dispatch(Utilities.actionCreator("SET_EMAIL", "hello@gmail.com"));
store.dispatch(new Action<>("SET_NAME", "Manoj Gupta"));
store.replaceReducer((action, state) -> state);
```

`DuxStoreBuilder` methods:

| Method | Purpose |
| --- | --- |
| `setInitialState(T)` | Seed state (required). |
| `setReducer(Reducer<T>)` | Set the reducer (required). |
| `addListener(Consumer<T>)` | Add a subscriber (optional, repeatable). |
| `setMiddleware(Middleware<T>)` | Attach a single middleware (optional). |
| `enableAsyncNotifications()` | Run subscriber notifications on virtual threads (optional; default synchronous). |
| `build()` | Returns a `DuxStore<T>`. |

`DuxStore` also implements `Store<T>` (`dispatch`, `getState`, `subscribe`, `replaceReducer`, `goBack`, `goForward`) and adds `List<String> getActionHistory()`.

When using a single reducer for multiple concerns, combine them with `Utilities.combineReducer(reducerA, reducerB)`. Notes: `combineReducer` runs every reducer in order, threading state through each; with no reducers it returns the input state unchanged.

---

## Time travel (all APIs)

`DuxStore` and `Slice` support `goBack()` / `goForward()`.

- Initial state is recorded as `STORE_INITIALIZATION` at history index 0; only actions that change state are recorded.
- Checkpoints are captured every 10 changes (`TimeTravel.snapshotThreshold`); at most 100 checkpoints are retained (`TimeTravel.snapshotNumberLimit`). Exceeding the limit evicts the oldest 10 snapshots.
- `goBack()` resumes from the nearest retained checkpoint, replays actions after it through middleware and the reducer, then notifies subscribers once.
- `goForward()` applies the next recorded action and notifies.
- Going back past the oldest retained snapshot throws `TimeTravelExceededException`.
- `DuxStore.getActionHistory()` returns action types up to the current history index.

Because time travel replays actions, make reducers deterministic. Middleware runs during replay too.

## Exceptions

| Exception | Type | When |
| --- | --- | --- |
| `InvalidActionException` | checked | `Slice.getAction(type)` for an unregistered action type. |
| `TimeTravelExceededException` | runtime | `goBack()` targets evicted history. |
| `AsyncNotificationException` | checked | Wraps async subscriber failures logged by `AsyncProcessor`. |

Reflection builder failures (missing base package, missing no-arg constructor) throw `RuntimeException`.

## Choosing between the APIs

- **Per-user / per-session state** → Dux Slice API (Approach 1). Each client gets its own `Slice` instance with exactly the reducers it needs.
- **Application-global state** → Auto Reflection API (Approach 2). Reducers are decoupled classes; the store assembles itself from the classpath.
- **Single reducer / legacy code / async notifications toggle** → Original Store API (Approach 3).

All APIs share the same downstream behavior: middleware, state-change detection, time travel, and thread-safe dispatch via `ReentrantLock`. Only the v1 `DuxStoreBuilder` exposes `enableAsyncNotifications()`.

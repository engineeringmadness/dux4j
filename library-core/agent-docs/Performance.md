# Performance

Dux4j targets Java 21. The dispatch hot path in `DuxStore` is: clone the state, apply the reducer, detect whether the state changed, record time-travel history, and notify subscribers.

## Java 21 optimizations

1. **Equals-based change detection (issue #54)** — `State.hasChanged(State)` uses `equals` when the state class overrides it, and falls back to the reflection-based `diff` otherwise. State classes should override `equals`/`hashCode` (for example with Lombok `@EqualsAndHashCode`) to get the fast path.
2. **Synchronous notifications by default (issue #55)** — subscribers run on the dispatching thread before `dispatch` returns, preserving dispatch/notification ordering. `DuxStoreBuilder.enableAsyncNotifications()` opts into asynchronous delivery.
3. **Virtual threads for async notifications (issue #57)** — asynchronous notifications run on virtual threads (`AsyncProcessor`), so blocking subscribers do not starve a shared platform thread pool. Virtual threads did not help CPU-bound dispatch, which is serialized.
4. **`ReentrantLock` instead of `synchronized` (issue #58)** — `DuxStore` now guards dispatch, state access and time travel with a `ReentrantLock`. On Java 21 a virtual thread entering a `synchronized` block pins its carrier thread (fixed by JEP 491 in Java 24), so this avoids pinning when virtual threads call `dispatch`/`getState`. The decision was evaluated with `VirtualThreadDispatchTest` in the perf pack.
5. **`DuxSlice` O(1) reducer lookup (issue #56)** — reducers are looked up through a lower-cased `Map` key and action types are validated against a `Set`.
6. **Time travel and cleanup (issue #59)** — `checkpointStates` is guarded like `actions`, `getFullActionHistory` limits the stream to `index + 1`, uses Java 21 sequenced-collection accessors, and dead builder options/unused fields were removed.

## Benchmark

`mvn test -Pperf`, JDK 21.0.12, 12 cores. Baseline is `master` (8673f71) measured in a temporary worktree in the same environment.

| Test | master | optimized |
|---|---|---|
| `DispatchThroughputTest` — 100k dispatches | 0.099 s (1,008,018 ops/s) | 0.046 s (2,165,622 ops/s) |
| `LargeStatePerformanceTest` — 5k dispatches, 600 items | 0.121 s | 0.082 s |
| `MiddlewareOverheadTest` — 50k, no middleware | 0.014 s | 0.004 s |
| `MiddlewareOverheadTest` — 50k, single middleware | 0.070 s | 0.012 s |
| `MiddlewareOverheadTest` — 50k, composed 3x | 0.045 s | 0.023 s |
| `NotificationLatencyTest` — average | 0.076 ms | 0.002 ms |
| `NotificationLatencyTest` — max | 7.313 ms | 0.116 ms |
| `TimeTravelPerformanceTest` — 5k dispatches | 0.013 s | 0.005 s |
| `ReflectionScanPerformanceTest` — 10 builds | 0.204 s | 0.166 s (unchanged path; noise) |
| `VirtualThreadDispatchTest` — 200 VT x 1,000 | — (new) | 0.081 s (2,462,314 ops/s) |

A second optimized run produced `DispatchThroughputTest` 0.037 s (2,733,420 ops/s), `LargeStatePerformanceTest` 0.081 s, notification latency avg 0.002 ms / max 0.102 ms, and `VirtualThreadDispatchTest` 0.078 s (2,577,838 ops/s).

These are single-run wall-clock measurements per test (the tests include their own warmup where present); treat them as directional rather than statistically rigorous.

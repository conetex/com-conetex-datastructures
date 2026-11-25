# `AvlTree2mfr2` locking-analysis findings

## Scope and source pin

These findings were derived from:

- `../../../src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java`
- analyzed attachment: `AvlTree2mfr2.java`
- SHA-256: `41b1188ccde0dbc5a8c31064ffdc95fa0d1db118d63f618a0d5c58f5793a589f`
- analysis date: 2026-11-25

The attachment is a post-Javadoc working-tree state. The SHA-256, rather than a Git commit, is therefore the authoritative source pin.

This document deliberately separates noteworthy findings from the neutral protocol description in `../../locking-protocol.md`. It is an implementation analysis, not a formal correctness proof.

## Executive summary

The implementation combines three mechanisms that solve different parts of the concurrency problem:

1. node-local custom read/write ownership;
2. optimistic structural validation using `structureVersion` and `downRotationGeneration`;
3. multi-node locking for repair and rotation.

The main optimization constraint is that these mechanisms overlap but are not interchangeable. Node locks exclude participating operations. Version and generation validation protect optimistic insertion, which deliberately does not acquire read locks during traversal. Repair additionally uses Java object monitors, creating a second lock domain that must be included in deadlock analysis.

## Finding 1: `tryLockRead()` and `lockRead()` have different admission semantics

### Observation

`lockRead()` allows acquisition despite queued writers or upgraders when the current thread:

- already owns a read hold; or
- owns the write lock.

`tryLockRead()` first rejects the attempt whenever either `waitingWriters` or `waitingUpgraders` is positive. This rejection also applies to an existing reader and to the current write owner.

### Consequence

`tryLockRead()` is not simply the immediate, non-blocking form of `lockRead()`. Code cannot safely substitute one for the other based only on whether waiting is acceptable.

### Optimization relevance

A shared acquisition predicate could simplify the implementation, but changing either method would change fairness or reentrancy behavior. Before doing so, decide whether the stricter `tryLockRead()` behavior is intentional, especially because `findInTree()` spins on this method.

## Finding 2: reentrant read-to-write upgrade can self-deadlock

### Observation

`lockUpgrade()` removes exactly one read hold before waiting for:

```java
activeReadHolds == 0
```

If the thread owns more than one read hold, at least one self-owned hold remains. The same thread then waits inside the upgrade and cannot release that remaining hold.

The implementation prints a diagnostic when it detects multiple holds, but it still enters the wait path.

### Consequence

A reachable call with reentrant read depth greater than one can block indefinitely and can also hold up other waiters.

### Qualification

The implementation defect is concrete. Whether current production paths can reach it requires caller analysis or a targeted test. The present source does not appear to use `lockUpgrade()` in the main insert/find paths, so this should not be presented as an observed runtime failure without such evidence.

### Recommended safeguard

Either:

- enforce exactly one current-thread read hold and throw before modifying lock state; or
- explicitly convert all current-thread read holds and define how the original read depth is restored if needed.

The first option is structurally simpler.

## Finding 3: upgrade and downgrade are non-atomic transitions

### Upgrade

`lockUpgrade()` removes a read hold before obtaining write ownership. Another operation may modify the node while the upgrader waits.

### Downgrade

`lockDowngrade()` releases write ownership before calling `lockRead()`. Another writer may acquire and modify the node in the gap.

### Consequence

Neither operation preserves an uninterrupted protection interval. Any observation made before the transition must be considered stale unless revalidated afterward.

### Optimization relevance

Method names such as `lockUpgrade` and `lockDowngrade` can suggest atomic conversion. Refactoring callers under that assumption would be unsafe. Renaming or stronger Javadoc may reduce that risk if these methods remain.

## Finding 4: `structureVersion` and `downRotationGeneration` are complementary

### `structureVersion`

The version acts like a node-local sequence counter:

- even means no currently active structurally marked write period;
- odd means structural mutation is in progress;
- numeric inequality detects a completed mutation that began and ended between observations.

Parity alone is therefore insufficient. The equality checks are essential.

### `downRotationGeneration`

A completed rotation can return all relevant versions to stable even values while leaving a traversal cursor attached to a node that moved downward. `downRotationGeneration` detects that movement and prevents a stale node from being accepted as a recovery anchor.

### Consequence

Removing generation checks merely because version checks exist would weaken recovery validation. Conversely, generation checks do not replace structural versioning because they cover downward movement, not every structural mutation interval.

## Finding 5: optimistic insertion depends on commit-time revalidation

### Observation

Insertion traverses without read locks. Before committing a leaf it:

1. acquires structural write ownership of the target node;
2. checks that the target version is the previously observed even version plus one;
3. revalidates the expected parent version and bidirectional parent-child relation;
4. checks that the intended child edge is still empty;
5. only then publishes the child.

### Consequence

The optimistic traversal itself does not establish permission to mutate. The validation after acquiring the write lock closes the race with repair and rotation.

### Optimization relevance

The post-acquisition checks are not redundant repeats of traversal checks. Removing them would allow publication based on a snapshot that became stale while the inserter waited for the write lock.

## Finding 6: value-only write mode deliberately remains invisible to structural validation

### Observation

`lockValueWrite()` excludes read-locking operations and foreign writers but does not initially change `structureVersion`. Existing-key updates use this mode to replace the volatile `value` without invalidating optimistic structural traversal.

### Consequence

An optimistic traversal can overlap a value update because the topology remains unchanged. A read-locked lookup cannot read that node concurrently because the value writer excludes its read hold.

### Required invariant

Only genuinely non-structural changes may remain version-silent. Any mutation affecting `left`, `right`, `parent`, topology-dependent height interpretation, or recovery validity must enter structural marking on every relevant node.

## Finding 7: repair uses two independent lock domains

### Observation

Repair combines:

- `synchronized(parent)` and `synchronized(current)` on the node objects; and
- custom write ownership guarded internally by each node's `nodeLock`.

The observed acquisition sequence is:

```text
monitor(parent)
→ custom write(parent)
→ monitor(current)
→ custom write(current)
→ descendant custom write locks
```

### Consequence

Owning a Java node monitor does not imply owning the node's custom write lock, and vice versa. Deadlock analysis must include both resources.

### Optimization relevance

A new path that first takes a descendant custom lock and then attempts an ancestor object monitor could form a cycle with the repair path. Any lock simplification should either preserve one documented global order or deliberately remove one of the lock domains.

## Finding 8: rotation safety requires neighborhood locks and optimistic invalidation

### Observation

Rotation helpers rely on caller-held write locks for all nodes whose links or heights are changed. The locked neighborhood can include:

- parent;
- current node;
- both direct children;
- both children of the heavy child;
- both children of the inner pivot for a double rotation.

The rotation then rewires volatile links, recalculates heights, and increments `downRotationGeneration` for nodes moved downward.

### Consequence

The multi-node locks protect operations that participate in the locking protocol. They do not directly block optimistic insertion traversal. Structural version transitions and generation increments are what make the rotation visible to that traversal.

### Optimization relevance

Reducing the locked neighborhood requires proving both:

1. no lock-participating operation can observe an unsafe partial rotation; and
2. every optimistic snapshot invalidated by the rotation still fails validation.

## Finding 9: `tryLockWrite()` allows barging

### Observation

`tryLockWrite()` tests active readers and current write ownership but does not consider `waitingWriters` or `waitingUpgraders`.

### Consequence

A new immediate writer may acquire ahead of already queued requests whenever the node becomes momentarily available. The protocol does not provide FIFO fairness.

### Optimization relevance

Barging can improve uncontended or opportunistic throughput, but it may increase tail latency or starvation risk. A fairness change should be benchmarked under contention rather than treated as an unqualified improvement.

## Finding 10: manual structural marking increases exception-safety obligations

### Observation

Repair obtains value-only write ownership and later calls `lockedMarkStructureOn()` and `lockedMarkStructureOff()` manually for parent and current.

The methods themselves do not verify ownership and are not an auto-closeable scope. Call sites are responsible for balanced use.

### Consequence

An exception between marking-on and marking-off can leave the version odd until final `unlockWrite()` repairs parity. The final release does provide a fallback when `writeLockMarksStructure` remains true, but intermediate control flow and multiple marked nodes still require careful auditing.

### Optimization relevance

A scoped structural-mutation abstraction could make balanced marking clearer. Such a refactoring must preserve the current ability to retain value-only write ownership before and after the marked interval.

## Finding 11: hand-over-hand lookup relies on overlapping endpoint read holds

### Observation

`findInTree()`:

1. read-locks the current node;
2. reads the selected child;
3. successfully read-locks that child;
4. only then releases the current node.

### Consequence

For every traversed edge, lookup briefly holds both endpoints. A rotation requiring either node's write lock cannot rewrite that edge during the handoff.

### Optimization relevance

Releasing current before acquiring next would remove this guarantee and would require version/relation validation comparable to optimistic insertion. The current overlap is therefore part of correctness, not merely conservative locking.

## Finding 12: current progress guarantees are limited

### Established by the implementation

- wait predicates are rechecked after wakeup;
- fresh blocking readers defer to queued writers and upgraders;
- interrupted blocking acquisition completes and restores interrupt status;
- spin loops yield every 64 retries.

### Not established

- FIFO ordering;
- starvation freedom for an individual writer or upgrader;
- bounded optimistic retries;
- lock-free or wait-free progress;
- global deadlock freedom across all multi-node paths.

### Consequence

Performance optimization should measure both throughput and tail behavior. A higher aggregate operation rate can conceal starvation or very long retries for particular threads.

## Finding 13: deletion is outside the current correctness envelope

The present deletion method is effectively a stub. The conclusions in this analysis cover current insertion, value update, lookup, repair, and rotation behavior.

A future deletion implementation must participate in the same protocol:

- node-local ownership;
- structural version marking;
- downward-movement generation updates where applicable;
- multi-node acquisition order;
- optimistic traversal invalidation;
- commit-time revalidation.

It should not be introduced as an independent locking design.

## Priorities before algorithmic optimization

### Priority 1: make protocol violations fail fast

Replace diagnostic-only handling of impossible ownership states with assertions, exceptions, or dedicated invariant checks in test builds. In particular, protect `lockUpgrade()` against multiple current-thread read holds.

### Priority 2: define and test global acquisition order

Document the complete order across node object monitors and custom locks. Add targeted tests that force opposing repair, insertion, lookup, and rotation schedules.

### Priority 3: make structural-mutation coverage auditable

For every topology-writing method, list:

- modified nodes and fields;
- write-held nodes;
- structurally marked nodes;
- generation increments;
- validation that forces optimistic readers to retry.

### Priority 4: preserve commit-time validation

Treat the validation under the insertion target's write lock as a correctness boundary. Optimize traversal or recovery independently first.

### Priority 5: benchmark fairness separately from throughput

For changes to writer preference, `tryLockRead()`, or barging, record at least:

- aggregate operations per second;
- per-thread operation counts;
- retry counts;
- p95/p99 acquisition or operation latency;
- longest observed wait;
- progress of writers and upgraders under sustained readers.

## Relationship to the other documents

- `../../locking-protocol.md` is the neutral mechanism and invariant map.
- `../../locking-interleavings.puml` visualizes representative schedules and lock order.
- This file, `AVL_TREE_LOCKING_FINDINGS.md`, isolates conclusions, risks, and optimization implications so they are not hidden inside the protocol reference.

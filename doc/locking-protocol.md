# `AvlTree2mfr2` locking and concurrency protocol

## Status and source pin

This document describes the implementation in:

- source: `src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java`
- analyzed attachment: `AvlTree2mfr2.java`
- SHA-256: `41b1188ccde0dbc5a8c31064ffdc95fa0d1db118d63f618a0d5c58f5793a589f`
- line endings: CRLF
- analysis date: 2026-11-25

The attachment contains the comprehensive locking Javadoc added immediately before this analysis. A reliable Git commit cannot be assigned to the attachment because it represents a working-tree state after that documentation change. The SHA-256 above is therefore the authoritative revision pin for this document.

This is an implementation analysis, not a formal proof. Statements are classified as:

- **Observed:** directly implemented by the pinned source.
- **Required invariant:** assumed by callers or necessary for an operation to be safe.
- **Risk / review point:** a behavior that deserves explicit validation before algorithmic optimization.

## 1. Concurrency model at a glance

Each `Node` owns a custom reentrant read/write protocol guarded by a private monitor, `nodeLock`. Tree operations combine that node-local protocol with volatile structural fields and, in repair code, Java monitor synchronization on the `Node` object itself.

There are therefore four distinct synchronization layers:

1. **`nodeLock` monitor** protects lock bookkeeping: reader ownership, write ownership, waiter counts, write hold count, and structural-mode flag.
2. **Node-local read/write ownership** excludes incompatible users of one node.
3. **Volatile structural metadata** (`left`, `right`, `parent`, `height`, `structureVersion`, `downRotationGeneration`) supports visibility and optimistic validation.
4. **`synchronized(node)` monitors** serialize portions of repair independently of `nodeLock`. They do not themselves confer `Node` read/write ownership.

The design is not a conventional `ReadWriteLock`. It additionally distinguishes value-only and structural writes and uses version parity to let insertion traverse without read locks.

## 2. Node-local state

| State | Guard / visibility | Meaning |
|---|---|---|
| `firstReader`, `firstReaderHoldCount` | `nodeLock` | Fast path for the first reader identity and its reentrant hold count. |
| `readerHolds` | `nodeLock` | Identity-based counts for readers other than `firstReader`. |
| `activeReadHolds` | `nodeLock` | Total holds, not number of reader threads. |
| `writeOwnerThread` | volatile and mutated under `nodeLock` | Current write owner, or `null`. |
| `writeHoldCount` | `nodeLock` | Reentrant write depth. |
| `waitingWriters` | volatile and mutated under `nodeLock` | Fresh write requests waiting to acquire. |
| `waitingUpgraders` | volatile and mutated under `nodeLock` | Read-to-write conversions waiting to acquire. |
| `writeLockMarksStructure` | `nodeLock` | Whether current write ownership is in structural mode. |
| `structureVersion` | volatile | Even means no structurally marked write period; odd marks an active structural mutation period. |
| `downRotationGeneration` | volatile | Detects that a node moved downward during rotation, including after version parity returned to even. |

### Required state invariants

For each node, the intended local invariants are:

1. `activeReadHolds` equals the sum of all per-thread read hold counts.
2. `writeOwnerThread == null` implies `writeHoldCount == 0`; a non-null owner implies `writeHoldCount > 0`.
3. A foreign write owner and active read holds do not coexist after an acquisition method returns.
4. If `writeLockMarksStructure` is true, `structureVersion` is intended to be odd; after structural final release it is intended to be even.
5. Calls ending in `Locked` generally rely on caller-held locks. Runtime diagnostics are not a substitute for the precondition.

The implementation enforces or maintains most of these operationally, but it does not assert them centrally.

## 3. Acquisition protocol

### 3.1 Read acquisition

`lockRead()` delegates to `waitForReadLock(false)`.

A read blocks while either condition is true:

- another thread owns the write lock; or
- the caller is a fresh reader, is not the write owner, and a writer or upgrader is queued.

Consequences:

- Read ownership is reentrant.
- A thread that already owns a read hold can reacquire despite queued writers/upgraders.
- The current write owner can acquire a read hold.
- Fresh readers defer to queued writers and upgraders, limiting writer starvation.
- Interruption does not cancel acquisition. The method remembers interruption, completes acquisition, then restores interrupt status.

`tryLockRead()` uses the same bookkeeping but a stricter immediate predicate: it fails whenever any writer/upgrader is queued, even for a reentrant reader or current write owner. It also fails for a foreign write owner. This difference matters: `tryLockRead()` is not simply the non-blocking equivalent of `lockRead()` with identical reentrancy/fairness exceptions.

`findInTree()` performs hand-over-hand read locking using `tryLockRead()`: acquire next, then release current. Thus every followed edge is read while both endpoint nodes are read-held for a short overlap.

### 3.2 Write acquisition

`lockWrite()` delegates to `waitForWriteLock(false, true)`.

A fresh writer:

1. increments `waitingWriters` under `nodeLock`;
2. waits until no foreign writer exists and `activeReadHolds == 0`;
3. decrements `waitingWriters`;
4. installs or reenters write ownership;
5. enters structural mode if needed.

Write ownership is reentrant for the owner. A structural acquire nested inside value-only ownership promotes that ownership to structural mode and increments `structureVersion` once.

`tryLockWrite()` performs the ownership test and update atomically under `nodeLock`. It ignores queued writers and upgraders. It fails if any read hold exists, including a read hold owned by the caller. Therefore it is not an upgrade operation.

### 3.3 Value-only write mode

`lockValueWrite()` acquires exclusive write ownership without changing `structureVersion` on the outermost acquire. Its intended use is value or metadata work that does not change traversable topology.

The mode still excludes readers and foreign writers. It may later be promoted by `lockedMarkStructureOn()`. `lockedMarkStructureOff()` increments the version back to even while write ownership remains held.

**Required invariant:** every mutation that can invalidate an optimistic structural snapshot must occur while all relevant nodes are structurally marked, not merely value-write-locked.

### 3.4 Upgrade

`lockUpgrade()`:

1. increments `waitingUpgraders`;
2. requires at least one read hold by the current thread;
3. removes exactly one such hold;
4. waits for all remaining readers and any foreign writer;
5. acquires structural write ownership.

The conversion is deliberately non-atomic: after releasing its read hold, the upgrader may wait while another operation proceeds. The caller must revalidate any state that could have changed during that gap.

**Risk / review point:** if the thread has more than one read hold, only one is removed. A remaining self-owned read hold keeps `activeReadHolds > 0`, so the same thread can wait forever. The source prints a diagnostic but does not prevent this case before entering the wait loop.

### 3.5 Downgrade

`lockDowngrade()` calls `unlockWrite()` and only then `lockRead()`. It is not atomic. Another writer can acquire and mutate the node in between. Code using this method must treat pre-downgrade observations as stale unless revalidated after the read hold is obtained.

### 3.6 Repair read acquisition

`lockRepair()` temporarily increments `waitingWriters`, then invokes `waitForReadLock(true)`. This has two effects:

- fresh ordinary readers see writer intent and defer while repair is acquiring;
- repair itself ignores queued writer/upgrader counts, but still waits for a foreign write owner.

After acquiring the read hold, `waitingWriters` is decremented and waiters are notified. The returned ownership is an ordinary read hold released with `unlockRead()`.

This is acquisition priority, not long-lived writer exclusion: once `lockRepair()` returns, the temporary writer-intent marker is gone.

## 4. Release, visibility, and notification

`unlockRead()` removes one current-thread hold under `nodeLock` and calls `notifyAll()`.

`unlockWrite()` decrements reentrant depth. Only final release:

1. ends structural marking by incrementing `structureVersion` if necessary;
2. clears `writeLockMarksStructure`;
3. clears `writeOwnerThread`;
4. calls `notifyAll()`.

The monitor release on `nodeLock`, plus volatile writes to topology/version fields, provides publication. Optimistic readers do not acquire `nodeLock`, so their safety depends primarily on volatile visibility and validation, not on the monitor happens-before edge alone.

## 5. Structural validation protocol

### 5.1 `structureVersion`

The version is used as a seqlock-style parity marker:

- even: no structurally marked write period is currently active on that node;
- odd: a structural mutation period is active;
- any change between two reads invalidates the optimistic snapshot.

A structural `lockWrite()` increments on outermost acquisition, making the version odd. Final `unlockWrite()` increments again, making it even. A value-only write leaves the version unchanged unless explicitly promoted with `lockedMarkStructureOn()`.

Version equality, not parity alone, is important. An operation can begin and finish between two observations, returning parity to even but changing the numeric value.

### 5.2 `downRotationGeneration`

Rotations increment this counter on nodes moved downward. It complements `structureVersion`: after a rotation completes, the version may again be stable and even, but a traversal cursor may refer to a node whose relation to ancestors changed. Recovery checks the generation to reject such stale anchors.

### 5.3 Optimistic insertion

`insertOptimistically()` traverses without read locks. For each step it validates:

- current node version is even;
- expected parent version is unchanged;
- expected parent-child relation still holds in both directions;
- current version remains unchanged after reading key/child;
- remembered down-rotation generations have not changed when selecting a recovery anchor.

At the mutation point, it acquires a write lock and validates again. Because structural acquisition increments the node version, the expected post-acquire value is the prior even version plus one. Only then does it publish a child or update structural metadata.

The value-update branch uses `lockValueWrite()` because it changes `value`, not topology.

### Linearization candidates

- Existing-key value update: assignment to `state.current.value` while value-write ownership is held.
- Leaf insertion: assignment in `publishChildLocked()` to `left` or `right` while the parent is structurally write-locked.
- Empty-tree insertion: assignment to `rootroot.right` while the sentinel is structurally write-locked.
- Lookup hit: reading `current.value` while the node remains read-held.

These are candidates derived from the implementation. A formal linearizability argument would also need the public API contract and all mutation paths, especially deletion when implemented.

## 6. Repair and rotation protocol

### 6.1 Repair iteration

`repairLocalIteration()` first snapshots `current.parent`, then acquires:

1. Java monitor of `parent`;
2. value-only write ownership of `parent` if not already owned;
3. Java monitor of `current`;
4. value-only write ownership of `current`.

It then revalidates the parent-child relation. If rotation may occur it promotes both nodes to structural mode, locks children and required descendants, performs the local operation, ends structural marking, and finally releases current then parent write ownership.

The Java object monitors and custom locks are different resources. The observed order on this path is:

`monitor(parent) -> write(parent) -> monitor(current) -> write(current) -> descendant write locks`

Any new path introduced by optimization must be checked against this order to avoid cycles.

### 6.2 Neighborhood locking

`lockChildrenAndRebalance()` assumes `parent` and `current` are already write-held, then acquires `left` followed by `right` when present. Heavy-side helpers acquire grandchildren in a fixed local left-to-right order. Double rotation may acquire two additional pivot children.

The locked set can therefore include:

- `parent`
- `current`
- both direct children
- both children of the heavy child
- for double rotation, both children of the inner pivot

Rotation methods themselves do not acquire or release locks. They rely entirely on the caller-provided locked neighborhood.

### 6.3 Rotation publication

A rotation rewires volatile child and parent links while all participating nodes are write-held and the principal nodes are structurally marked. It then recalculates heights and increments `downRotationGeneration` on nodes moved downward.

The structural-marking scope is particularly important because optimistic insertion does not participate in read locking. Multi-node exclusion protects lock-based readers/writers; version and generation changes are what force optimistic traversals to retry or recover.

## 7. Representative interleavings

Detailed sequence diagrams are in `AVL_TREE_LOCKING_INTERLEAVINGS.puml`.

### A. Lookup versus rotation

1. Lookup read-holds current node and snapshots the next child.
2. Lookup successfully read-locks that child before releasing current.
3. Rotation needing either endpoint must wait for the corresponding read holds.
4. Lookup therefore never follows an edge while neither endpoint is protected.

Result: hand-over-hand lookup is protected by node-local exclusion, not by version validation.

### B. Optimistic insertion traversal versus rotation

1. Insert reads an even version and a child edge without read locks.
2. Rotation structurally marks relevant nodes, rewires edges, increments generations, and returns versions to even.
3. Insert's repeated version/relation/generation validation detects the overlap.
4. Insert either retries locally from a validated recovery anchor or restarts at the root.

Result: safety depends on complete structural marking of every edge mutation and correct generation updates for downward movement.

### C. Value update versus optimistic traversal

1. Update obtains value-only write ownership; version remains even.
2. Optimistic structural traversal may continue because topology is unchanged.
3. A read-locked lookup cannot concurrently read that node because value-write ownership excludes its read hold.

Result: version silence is intentional only because the mutation is non-structural.

### D. Repair rotation versus leaf insertion

1. Repair holds parent/current value-write locks and promotes them to structural mode before rotation.
2. Insertion can traverse optimistically but cannot commit on a write-held target node.
3. After acquiring its target write lock, insertion checks the expected odd version transition and parent relation.
4. If rotation overlapped, validation fails and insertion recovers/restarts before publishing.

Result: the commit-time revalidation is essential; optimistic traversal alone is insufficient.

### E. Two upgrades

Two threads can each advertise upgrade intent and remove one read hold. If each owned exactly one read hold, both eventually see `activeReadHolds == 0`; one acquires write ownership and the other waits. If either retained a reentrant read hold, that thread can block the entire upgrade set indefinitely.

## 8. Progress properties

### Observed

- Blocking acquisition uses `notifyAll()` and predicate loops, so spurious wakeups are handled.
- Fresh blocking readers yield to queued writers/upgraders.
- `tryLockRead()` callers spin with `Thread.onSpinWait()` and yield every 64 retries.
- Optimistic insertion similarly retries with spin/yield backoff.
- There is no timeout or cancellation path for blocking lock acquisition.

### Not established by the source alone

- starvation freedom for a particular writer or upgrader;
- bounded retry count for optimistic insertion;
- deadlock freedom across all multi-node paths;
- lock-free or wait-free progress;
- fairness among queued writers.

Java monitor wakeup order is unspecified. Writer preference prevents one common reader-starvation pattern but does not establish FIFO fairness.

## 9. Risks and optimization guardrails

1. **Reentrant upgrade self-deadlock:** `lockUpgrade()` removes one read hold only. Convert the printed diagnostic into an enforced precondition or explicitly support full hold conversion before optimizing around upgrades.
2. **Two lock domains:** `synchronized(node)` and `nodeLock` are separate. Any refactoring must preserve a global acquisition order or eliminate one domain deliberately.
3. **Manual structural marking:** `lockedMarkStructureOn/Off()` are not protected by `try/finally` at the abstraction boundary. An exception between calls could leave odd version parity until final write release; audit every call site before changing exception behavior.
4. **`tryLockRead()` reentrancy difference:** queued writers make it fail even for an existing reader, unlike blocking `lockRead()`. Do not treat the two APIs as predicate-equivalent.
5. **`tryLockWrite()` barging:** it ignores waiter counts. This may improve fast-path throughput but can worsen fairness.
6. **Non-atomic downgrade and upgrade:** both require caller-side revalidation. An optimization must not silently assume continuity of protection.
7. **Optimistic traversal completeness:** every topology mutation must update the covered nodes' versions and downward generations consistently. One unmarked mutation invalidates the validation argument globally.
8. **Unlock diagnostics:** several ownership anomalies currently print warnings before a later operation throws or waits. Replace diagnostics with explicit invariants/tests before performance tuning, so optimization failures are fail-fast and reproducible.
9. **Deletion is not implemented:** conclusions apply to current insertion, update, lookup, repair, and rotation behavior. A future deletion path must be integrated into the same version/generation and lock-order protocol.

## 10. Validation checklist for algorithm changes

Before accepting an optimization, answer all of the following for each changed path:

- Which node fields are read or written?
- Which custom node locks are held at each access?
- Which Java object monitors are held?
- Is the operation value-only or structural?
- Which `structureVersion` values become odd, and when do they return even?
- Which nodes move downward, and where is `downRotationGeneration` incremented?
- What is the total multi-node acquisition order?
- Can a caller retain a read hold while waiting for write ownership?
- Where is state revalidated after a non-atomic transition?
- What is the linearization candidate?
- What forces an overlapping optimistic traversal to retry?
- What happens on exception between acquisition, structural marking, mutation, and release?
- Which stress test exercises the exact competing operations?

## 11. Suggested proof obligations for the next optimization phase

The implementation would benefit from turning the following into explicit, testable obligations:

1. **Local ownership conservation:** reader and writer bookkeeping remains internally consistent after every public/package-private lock method.
2. **Structural parity:** every externally visible structural mutation is bracketed by odd/even version transitions on every node whose optimistic snapshot can be invalidated.
3. **Recovery soundness:** a recovery candidate accepted by `tryRecoveryPosition()` is a live, bidirectionally linked child of the returned parent at the validation point.
4. **Rotation neighborhood closure:** every node whose pointer or height is modified is write-held for the mutation interval.
5. **Acyclic acquisition:** all repair/rotation paths obey one global node order or otherwise prove absence of cycles.
6. **Lookup handoff safety:** before releasing the current read hold, lookup has either returned or acquired the selected child read hold.
7. **Commit validation:** insertion publishes only after target version, target edge, and parent relation have been revalidated under target write ownership.

These obligations provide a better basis for optimization than method-level locking descriptions alone.

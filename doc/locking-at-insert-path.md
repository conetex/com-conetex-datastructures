# `AvlTree2mfr2`: locking protocol as used by insert

## Purpose

This document narrows the general locking analysis to the complete insertion lifecycle:

```text
optimistic search
→ existing-key update or new-child publication
→ height repair
→ rebalance
→ rotation when required
```

It answers two separate questions:

1. Which parts of the locking protocol are actually used by insert and its repair path?
2. Which lock methods merely exist in `Node` but are used by another operation or are currently unused?

Source pin:

- `src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java`
- SHA-256: `41b1188ccde0dbc5a8c31064ffdc95fa0d1db118d63f618a0d5c58f5793a589f`
- analysis date: 2026-11-25

## Short answer about read locks

**The insert path does not acquire a read lock, including its synchronous repair, rebalance, and rotation work.**

The active read-lock caller in the analyzed implementation is `findInTree()`, which uses `tryLockRead()` and `unlockRead()` for hand-over-hand lookup traversal.

`lockRead()` is also called by `lockDowngrade()`, but `lockDowngrade()` is not part of the insert path. `lockRepair()` exists and produces a special read acquisition, but no call to `lockRepair()` is present in the analyzed source.

Read locking nevertheless affects insert indirectly:

- a read-locked lookup can delay an insert's write acquisition on the same node;
- queued insert/repair writers affect whether new read acquisitions succeed;
- rotations wait for read holds on every node they need to write-lock.

So read locks remain part of the **interaction boundary around insert**, but not part of insert's own successful execution path.

## Protocol relevance matrix

| Protocol element | Optimistic insert search | Update existing key | Publish new child | Repair/rebalance | Rotation | Current classification |
|---|---:|---:|---:|---:|---:|---|
| `structureVersion` reads/checks | Direct | Direct precondition | Direct | Indirectly maintained | Directly changed | Core insert mechanism |
| `downRotationGeneration` | Direct | No value-update role | Direct recovery check | Maintained by rotations | Directly incremented | Core recovery mechanism |
| `tryRecoveryPosition()` / relation validation | Direct | No | Direct retry/recovery | Produces concurrent changes | Detects rotation effects | Core insert mechanism |
| `lockValueWrite()` | No | Direct | No | Direct on repair nodes | Promoted before structural work | Core update/repair mechanism |
| `lockWrite()` | Root/target commit only | No | Direct | Children/descendants | Direct neighborhood exclusion | Core insert/rotation mechanism |
| `tryLockWrite()` | No observed insert call | No | No | No observed path | No observed path | Protocol capability, not insert path |
| `lockedMarkStructureOn/Off()` | No | No | No | Direct | Brackets rotation | Core repair/rotation mechanism |
| `unlockWrite()` | Commit release | Update release | Direct | Direct | Direct | Core insert mechanism |
| `tryLockRead()` / `unlockRead()` | Not called | Not called | Not called | Not called | Not called | Lookup-only caller; competes with insert |
| `lockRead()` | Not called | Not called | Not called | Not called | Not called | Reached through downgrade, not insert |
| `lockRepair()` | Not called | Not called | Not called | Not called | Not called | Present but currently unused |
| `lockUpgrade()` | Not called | Not called | Not called | Not called | Not called | Present but not on insert path |
| `lockDowngrade()` | Not called | Not called | Not called | Not called | Not called | Present but not on insert path |
| `waitingWriters` | Indirect | Indirect | Direct while waiting | Direct while waiting | Direct while waiting | Affects interaction with readers |
| `waitingUpgraders` | Indirect only | Indirect only | Indirect only | Indirect only | Indirect only | No insert-side upgrade observed |
| `synchronized(parent/current)` | No | No | No | Direct | Direct enclosing coordination | Repair-specific second lock domain |

“Indirect” means insert does not call the mechanism at that point, but concurrent users of the mechanism can delay or invalidate insert.

## End-to-end insert path

## Phase 1: optimistic descent

`insertOptimistically()` walks the tree without acquiring read locks.

For each step it samples and validates:

- current node `structureVersion`;
- expected parent `structureVersion`;
- expected parent-child direction;
- reverse `current.parent` relation;
- selected child;
- current and selected-node `downRotationGeneration` values used for recovery;
- repeated current version after reading traversal state.

### What protects this phase?

No mutual-exclusion lock protects the traversal snapshot. Safety instead depends on volatile visibility plus validation:

- odd version means an active structural mutation;
- changed version means a mutation overlapped the observation;
- changed relation means the cursor is no longer attached as expected;
- changed downward generation means a candidate moved down during rotation.

### What happens on interference?

The inserter attempts to recover from a validated nearby position. If none is valid, it restarts from the sentinel/root.

This is where repair and rotation participate in insert concurrency even though the inserter owns no locks: their version and generation changes force the optimistic path to reject stale state.

## Phase 2A: existing-key update

When the key already exists, insert becomes an update:

1. acquire `lockValueWrite()` on the current node;
2. confirm the key still matches as required by the path;
3. assign the volatile value;
4. `unlockWrite()`.

### Why value-only write?

The operation changes payload, not topology. It therefore needs exclusion from read-locked lookups and other writers, but it intentionally does not invalidate optimistic structural traversal through `structureVersion`.

### Read-lock interaction

Although update itself never read-locks, an existing `findInTree()` read hold prevents value-write acquisition until the lookup releases that node.

## Phase 2B: publish a new child

When insertion reaches an empty child edge:

1. acquire structural `lockWrite()` on the target/current node;
2. structural acquisition changes its even version to the expected odd version;
3. revalidate version, parent version, bidirectional relation, and empty child edge;
4. link the new node with `publishChildLocked()`;
5. perform local height work or launch repair;
6. release the originally locked node in `finally`.

For empty-tree insertion the same pattern is applied to the sentinel `rootroot` and its `right` edge.

### Why this is the commit boundary

The optimistic search located a candidate edge but did not reserve it. The target write lock plus post-acquisition validation decides whether the candidate is still valid. Child publication is therefore the insertion linearization candidate for a new key.

### Read-lock interaction

A concurrent lookup holding a read lock on the target delays this write acquisition. Conversely, once insert is queued as a writer, fresh `tryLockRead()` calls on nodes where `waitingWriters > 0` fail and retry.

## Phase 3: handoff into repair

After publication, the code either recalculates a local height or invokes `rebalanceRepairWithWriteLocks(inserted)`.

The naming is important: the repair path is based on **write ownership**, not read ownership. The new node provides the starting point; repair walks toward or around ancestors while repeatedly validating parent-child relationships.

The originally write-locked insertion node is released through the surrounding `finally` according to the traversal handoff contract.

## Phase 4: local repair iteration

`repairLocalIteration()` coordinates parent and current through two lock domains:

```text
synchronized(parent)
→ parent.lockValueWrite()
→ synchronized(current)
→ current.lockValueWrite()
```

After acquisition it revalidates the parent-child relationship and repair direction.

### Why value-write first?

Repair may discover that no topology change is required and only height metadata needs work. Value-write ownership provides exclusion without immediately making structural versions odd.

### When repair becomes structural

If rebalance/rotation will modify topology, repair calls:

- `parent.lockedMarkStructureOn()`;
- `current.lockedMarkStructureOn()`.

This converts the already held value-write periods into structurally visible mutation windows without releasing exclusive ownership.

After structural work it calls the corresponding `lockedMarkStructureOff()` methods, while still retaining write ownership until the enclosing `finally` blocks release it.

## Phase 5: lock the rotation neighborhood

`lockChildrenAndRebalance()` assumes parent and current are already write-held. It then locks the nodes required by the chosen rebalance case.

Depending on single or double rotation, this can include:

- left child;
- right child;
- the heavy child's left and right children;
- the inner pivot's children.

These are structural write locks. No read lock is used to inspect or stabilize the neighborhood.

The locked neighborhood has two jobs:

1. exclude lock-participating lookup/update/repair operations from nodes being rewired;
2. ensure that all modified links and heights are changed under write ownership.

It does not directly exclude the lock-free optimistic insert traversal. The surrounding structural versions handle that interaction.

## Phase 6: rotate and publish the repaired topology

Rotation methods operate under caller-provided locks. They:

- rewrite volatile `left`, `right`, and `parent` links;
- recalculate affected heights;
- increment `downRotationGeneration` on nodes moved downward.

The parent/current structural versions are odd while these changes occur and are advanced again when structural marking ends.

### Effect on another inserter

A concurrent optimistic inserter may read during the rotation because it owns no read lock. It must detect the overlap through one or more of:

- odd version;
- changed numeric version;
- invalid parent-child relation;
- changed downward generation;
- failed commit-time validation after acquiring its target write lock.

No single check should be described as protecting every rotation race by itself.

## Phase 7: release and continue/finish repair

Descendant locks are released by the rebalance helper's `finally` structure. Structural marks on current and parent are ended. Then custom write ownership and Java monitors are released according to the repair iteration's nesting.

Repair may continue with another node/direction until height and balance conditions no longer require propagation.

## Where read locking actually appears

## `findInTree()`

The lookup path is hand-over-hand:

```text
tryLockRead(current)
→ choose next
→ tryLockRead(next)
→ unlockRead(current)
```

This briefly protects both endpoints of each followed edge. A rotation or insertion needing a write lock on either endpoint waits or retries until the corresponding read hold is gone.

## `lockDowngrade()`

This helper releases write ownership and then calls `lockRead()`. It is not called in the analyzed insert/repair path, and its transition is non-atomic.

## `lockRepair()`

Despite its name, this helper acquires a read hold while temporarily advertising writer intent. No call site is present in the analyzed source. The active repair algorithm uses value-write and structural-write ownership instead.

## Practical classification for insert optimization

### Directly in the insert critical path

- optimistic version/relation/generation reads;
- root or target `lockWrite()` and `unlockWrite()`;
- `lockValueWrite()` for existing-key update;
- post-lock commit validation;
- child publication;
- value-write repair ownership;
- structural marking during topology changes;
- descendant structural write locks;
- volatile link rewrites;
- height recalculation;
- downward-generation increments.

### Not called by insert, but able to contend with it

- `tryLockRead()` / `unlockRead()` in `findInTree()`;
- writer/upgrader waiter counters that change reader admission;
- other writers and repair threads on overlapping nodes.

### Present in the protocol but not part of current insert

- `lockRead()` as a direct insert operation;
- `lockRepair()`;
- `lockUpgrade()`;
- `lockDowngrade()`;
- `tryLockWrite()`.

This final category matters when interpreting general lock findings. For example, the reentrant-upgrade self-deadlock risk is a real protocol issue, but it is not currently an insert-path issue unless future refactoring introduces `lockUpgrade()` there.

## Insert-focused optimization guardrails

1. Do not add read locks to optimistic descent without first quantifying the cost and explaining which validation mechanism they replace.
2. Do not remove commit-time validation merely because traversal already validated the same fields.
3. Keep value-only update version-silent only while it remains topology-neutral.
4. A repair optimization must account for both Java node monitors and custom node write locks.
5. Any smaller rotation lock set needs a field-by-field coverage argument.
6. Every topology mutation must remain visible to lock-free insert traversal through versions, relations, generations, or an equivalent replacement protocol.
7. Benchmark lookup contention separately: read locks are absent from insert itself but can still determine insert write-lock latency.
8. Keep general-protocol findings separate from insert-path findings. Unused helpers should not drive insert optimization unless the intended design will start using them.

## One-sentence model

**Insert searches optimistically without read locks, commits under a node write lock, and repairs under a multi-node value/structural write protocol; read locks belong to concurrent lookup and influence insert through contention, not through insert-side acquisition.**

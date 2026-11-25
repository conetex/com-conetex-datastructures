# Locking along the insert lifecycle

## Source pin

`AvlTree2mfr2.java`, SHA-256 `317a79e6ffb14e1b37a3dcf5ac52da53b5227784462d20582800fc5bf18697be`, analyzed 2026-11-25.

## One-sentence model

Insert traverses optimistically without locks, commits an update or publication under exclusive node ownership, and repairs through value-write ownership promoted to structurally marked multi-node write ownership when topology changes.

## Lifecycle map

```text
insertOptimistically
├─ optimistic descent
│  ├─ version validation
│  ├─ parent-child validation
│  └─ generation-aware local recovery or root restart
├─ existing key
│  └─ value-only write → update value → release
└─ empty edge
   ├─ structural write on target
   ├─ commit-time revalidation
   ├─ publish child
   └─ repair when inserted as only child
      └─ rebalanceRepairWithWriteLocks
         └─ repairLocalIteration
            ├─ monitor + value-write parent/current
            ├─ structural promotion when topology may change
            ├─ lock rotation neighborhood
            ├─ rebalance/rotate
            └─ release and continue
```

## Phase 1: optimistic descent

No lock is acquired. Each step reads an even current version, validates the expected parent version and relation, reads key and selected child, and rechecks the current version before acting. Interference triggers local recovery through up to four remembered candidates or a root restart.

Protection comes from volatile publication and validation, not exclusion.

## Phase 2A: existing-key update

`lockValueWrite()` obtains exclusive ownership without changing `structureVersion`. The value is updated and ownership released. This keeps a topology-neutral update invisible to structural traversal validation.

Required assumption: the update must not change topology or metadata used by optimistic navigation.

## Phase 2B: new-child publication

The target node is structurally write-locked. Acquisition changes the previously read even version to the expected odd value. Under ownership, insert revalidates:

- `current.structureVersion == observedVersion + 1`;
- expected parent version;
- bidirectional parent-child relation;
- target child edge remains empty.

Only then does `publishChildLocked()` assign the edge. This second validation is a correctness boundary, not duplicated defensive checking.

## Phase 3: repair entry

If the new node was the target's only child, insertion invokes `rebalanceRepairWithWriteLocks(inserted)`. Its wrapper may release a write lock already held on `current.parent`; callers may not assume that ownership survives the call.

If the inserted node became a second child, the target height is recalculated locally and no repair loop is started there.

## Phase 4: repair iteration

For live `current.parent == parent`, the iteration acquires:

```text
synchronized(parent)
→ parent.lockValueWrite()
→ synchronized(current)
→ current.lockValueWrite()
```

It revalidates the relation after each relevant acquisition. If height correction alone suffices, it stays value-only. If local rebalance may rewrite topology, parent and current are promoted with `lockedMarkStructureOn()`.

## Phase 5: neighborhood locking

`lockChildrenAndRebalance()` locks current's direct children. Heavy-side helpers additionally lock grandchildren and, for double rotation, the inner pivot's children.

The maximum local set can include parent, current, both children, two heavy-child descendants, and two inner-pivot descendants. Locks protect lock-participating mutation. Odd versions and generation changes protect concurrent optimistic insert traversal.

## Phase 6: rotation

Rotation rewrites volatile `left`, `right`, and `parent` references, recalculates heights, and increments `downRotationGeneration` for nodes moved downward. Rotation methods do not acquire or release locks.

Another inserter detects overlap through odd or changed versions, invalid relations, changed generation, or failed post-acquisition validation.

## Phase 7: continuation and release

Descendant locks are released in helper `finally` blocks. Structural marking is ended for current and parent. Their write ownership and object monitors are then released. The repair loop selects an ancestor, the current node, or a descendant requiring repair and starts another self-contained iteration.

## Protocol relevance

| Mechanism | Insert role |
|---|---|
| `structureVersion` | Core traversal and commit validation. |
| `downRotationGeneration` | Core recovery validation after rotations. |
| `lockValueWrite()` | Existing-key update and repair staging. |
| `lockWrite()` | Empty-root/child commit and rotation neighborhood. |
| structural on/off promotion | Brackets repair topology mutation. |
| `synchronized(parent/current)` | Separate repair coordination layer. |
| `findInTree()` | No role in concurrent insert; naive analytical/test helper. |
| read locks/upgrades/downgrades | Removed from this revision. |

## Optimization guardrails

1. Preserve post-lock commit validation unless replaced by an equivalent reservation protocol.
2. Keep value-only mode version-silent only for topology-neutral work.
3. Include both object monitors and node locks in deadlock analysis.
4. A smaller rotation lock set needs field-by-field mutation coverage.
5. Every topology change must invalidate overlapping optimistic snapshots.
6. Recovery optimization must preserve generation checks for downward rotations.
7. Measure traversal retries separately from repair/rotation time before choosing the first optimization.

## Concurrent AVL tree architecture

This is the entry point for `AvlTree`. It states the global model and delegates mechanisms and rationale to specialized documents.

### Three phases

- **Optimistic descent:** insert and find read volatile topology without structure ownership. Both use the same search phase (`optimisticSearch`), which ends either at the node holding the key or at the validated empty edge where the key would be published. Find stops after the search phase and performs no publication or repair.
- **Publication commit:** at an empty edge, insert acquires stable, version-silent ownership of the target and revalidates. It creates the value exactly once, marks the target only while writing the child pointer, and publishes one fresh leaf.
- **Repair convergence:** if the target's height changed, the operation leaves the insert phase. It repairs from the target upward and discharges or transfers repair responsibility.

Active repair generally has priority over optimistic insert: invalidated traversal retries or recovers. Publication is the narrow exception because it creates the fresh node and therefore the repair obligation.

### Shared repair convergence

Repair is not the private upward unwind of one insertion. Concurrent publications and rotations may expose temporarily invalid nodes. A repair iteration must complete, ascend, retry, or transfer responsibility downward.

A run stops at the first consistent, unchanged ancestor, provided that:

- it has already changed something;
- it ascended to that node;
- it deferred no obligation.

A deferred obligation (descent to an invalid rotation input, or a retry after a rotation) makes the run continue to the root. See [repair-convergence.md](repair-convergence.md) for the full continuation and termination model.

### Invariants

**Always required**

- ownership is released by its owner;
- completed mutation windows leave `structureVersion` even;
- **I2:** `structureVersion` is odd exactly while the node's child pointers are written or its `downRotationGeneration` is raised;
- **I4:** whoever writes a node's height or child pointers checks that node's parent under lock or continues there;
- every repair obligation is completed or explicitly transferred.

**Temporarily allowed during convergence**

- stored height may lag a concurrent publication;
- a reachable node may be unbalanced;
- a heavy child or inner grandchild may be an invalid rotation input;
- repair invocations may discover overlapping work.

**Required after quiescence**

- stored and recursively computed heights agree;
- balance is in `[-1, 1]`;
- parent/child links are bidirectionally consistent;
- structural mutation versions are even.

### Mechanism boundaries

- `structureVersion` validates topology snapshots; it does not prove balance or repair completion. Stable ownership never changes it (I2).
- `downRotationGeneration` invalidates optimistic recovery anchors whose key range shrank in a rotation; it is not repair state.
- intrinsic node monitors make ownership transitions atomic and host the waiters; the outer `synchronized` blocks in repair are a measured performance workaround.
- `writeOwnerThread` is explicit non-reentrant structure ownership.
- `nodeValueLock` serializes atomic value updates.

### Documentation map

- [tree-structure.md](tree-structure.md): root sentinel, stable node identity, parent links, and rotations.
- [optimistic-traversal.md](optimistic-traversal.md): snapshot validation, recovery anchors, generations, and relation revalidation.
- [repair-convergence.md](repair-convergence.md): repair start, responsibility transfer, downward repair, and termination.
- [value-semantics.md](value-semantics.md): replacement, atomic update, value/structure overlap, and mixed ordering.
- [locking-at-insert-path.md](locking-at-insert-path.md): locks along the insert lifecycle.
- [locking-protocol.md](locking-protocol.md): ownership states, marking, waiting, and release.
- [locking-interleavings.puml](locking-interleavings.puml): selected synchronization interleavings.
- [../KIs/known-issues.md](../KIs/known-issues.md): central Known Issues index.
- [../ADRs/architecture-decision-records.md](../ADRs/architecture-decision-records.md): architecture decisions.

## Concurrent AVL tree architecture

This is the entry point for `AvlTree2mfr2`. It states the global model and delegates mechanisms and rationale to specialized documents.

### Three phases

- **Optimistic descent:** insert reads volatile topology without structure ownership.
- **Publication commit:** at an empty edge, insert briefly owns and marks the parent, revalidates, and publishes one fresh leaf.
- **Repair convergence:** the operation leaves the insert phase and discharges or transfers repair responsibility.

Active repair generally has priority over optimistic insert: invalidated traversal retries or recovers. Publication is the narrow exception because it creates the fresh node and therefore the repair obligation.

### Shared repair convergence

Repair is not the private upward unwind of one insertion. Concurrent publications and rotations may expose temporarily invalid nodes. A repair iteration must complete, ascend, retry, or transfer responsibility downward. See [repair-convergence.md](repair-convergence.md) for the full continuation and termination model.

### Invariants

**Always required**

- ownership is released by its owner;
- completed mutation windows leave `structureVersion` even;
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

- `structureVersion` validates topology snapshots; it does not prove balance or repair completion.
- `downRotationGeneration` invalidates optimistic recovery anchors moved downward; it is not repair state.
- intrinsic node monitors control repair admission and ownership-state transitions.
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
- [KIs/known-issues.md](KIs/known-issues.md): central Known Issues index.

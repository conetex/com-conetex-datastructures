# `AvlTree2mfr2` locking protocol

## Status

This document describes the accepted **Option A** protocol after cleanup of the rejected lexical-ownership experiment. The final post-cleanup source hash must be inserted after the committed Java file is uploaded.

## Synchronization domains

Each node has two independent domains:

1. **Value domain:** `nodeValueLock` serializes updates of the same node value.
2. **Structure domain:** the node's intrinsic monitor coordinates explicit non-reentrant structure ownership through `writeOwnerThread`, `wait()`, and `notifyAll()`.

Value update and structural repair/rotation may overlap on the same node. This relies on stable node identity, immutable keys, and the current absence of deletion.

## Why monitor ownership does not replace explicit ownership

The intrinsic monitor is held only during lexical `synchronized(node)` scopes. Explicit structure ownership remains active after leaving the monitor:

```text
enter synchronized(node)
→ wait until writeOwnerThread is null
→ set writeOwnerThread
→ optionally mark structureVersion odd
→ leave monitor
→ logical ownership continues
→ later re-enter monitor and unlock
```

Therefore, a repair thread entering `synchronized(node)` may still encounter an explicit owner established by another thread. `lockStructureStable()` is the required handoff bridge: it waits for that owner and records repair's own logical ownership.

## Structure ownership states

```text
UNOWNED
  ├─ lockStructureStable() → STABLE_EXCLUSIVE, version remains even
  └─ lockStructureWrite()  → STRUCTURAL_MUTATION, version becomes odd

STABLE_EXCLUSIVE
  └─ lockedMarkStructureOn() → STRUCTURAL_MUTATION, even → odd

STRUCTURAL_MUTATION
  ├─ lockedMarkStructureOff() → STABLE_EXCLUSIVE, odd → even
  └─ unlockStructure()        → UNOWNED, odd → even

STABLE_EXCLUSIVE
  └─ unlockStructure() → UNOWNED
```

Structure ownership is non-reentrant. Nested acquisition by the current owner fails fast.

`structureVersion` parity is the only structural-marking state. No separate marking flag exists.

## Repair protocol

Repair uses two layers deliberately:

```text
synchronized(parent)          admission control
→ lockStructureStable(parent) logical stable ownership
→ synchronized(current)       admission control
→ lockStructureStable(current)
→ mark parent/current odd only when topology changes
→ explicitly structure-lock dynamic descendants
→ rebalance/rotate
→ mark parent/current even
→ calculate continuation under stable ownership
→ unlock current and parent
→ exit monitors
```

The outer monitors shape contention. Removing them passed correctness checks but caused a large `parallel-create` regression. They remain part of the operational protocol.

The explicit stable locks are also required. The rejected Stage 3 experiment removed them while explicit writers still retained ownership beyond monitor exit. Repair then encountered already-odd nodes, threw `structure mutation is already marked`, and stalled.

## Structural marking

Repair parent/current use the explicit-owner methods:

```java
lockedMarkStructureOn();
lockedMarkStructureOff();
```

These require `writeOwnerThread == Thread.currentThread()` and validate version parity.

The transient `monitorMarkStructureOn/Off()` experiment has been removed. Monitor ownership alone is not a sufficient structural-ownership contract in the hybrid protocol.

`lockedMarkStructureOff()` remains intentional. It ends optimistic-traversal invalidation immediately after topology mutation while stable ownership remains held for post-rebalance continuation analysis.

## Optimistic insertion

Insertion traverses without locks and validates:

- even and unchanged `structureVersion`;
- parent-child direction and reverse parent relation;
- `downRotationGeneration` for recovery anchors.

Before child publication it acquires `lockStructureWrite()` and repeats target, parent, relation, and empty-edge validation.

## Value update

Existing-key updates synchronize only on `nodeValueLock`:

```java
synchronized (node.nodeValueLock) {
    node.value = valueUpdate.update(node.value);
}
```

This preserves exactly-once callback execution and prevents lost updates while remaining independent from structure ownership.

## Waiting and release

`writeOwnerThread` represents non-lexical ownership. The intrinsic node monitor provides atomic owner transitions and the waiter set.

`notifyAll()` remains required by the current predicate-loop protocol. Clearing `writeOwnerThread` does not wake waiters. Replacing `notifyAll()` would require a deliberate waiter-queue redesign.

Interruption does not cancel acquisition. Interrupt status is restored after ownership has been obtained.

## Current cleanup conclusion

Retain:

- repair admission monitors;
- `lockStructureStable()`;
- `lockStructureWrite()`;
- `unlockStructure()`;
- `writeOwnerThread`;
- `structureVersion` and `downRotationGeneration`;
- `notifyAll()`;
- explicit descendant structure locks.

The insert-path lock-cleanup phase is complete. Further changes are optimizations or broader ownership redesigns, not removal of unneeded lock machinery.

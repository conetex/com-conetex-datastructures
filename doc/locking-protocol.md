# `AvlTree2mfr2` concurrency protocol

## Source pin

- Source: `src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java`
- SHA-256: `16e40218f315a611701d042cd7cff63de5e787eadd7dc5fab03f73161c6dbabd`
- Analysis date: 2026-11-26

## Two independent node-local domains

Each node has two independent monitors:

| Domain | Monitor | Purpose |
|---|---|---|
| Value | `nodeValueLock` | Serializes `valueUpdate.update(existingValue)` for the same node. |
| Structure | `nodeStructureLock` | Provides non-reentrant exclusive ownership of links and structural metadata. |

A value update and structural repair/rotation on the same node may overlap. This is intentional: rotations preserve node identity and do not access `value`; deletion is not implemented.

## Structure ownership states

```text
UNOWNED
  ├─ lockStructureStable() → STABLE_EXCLUSIVE
  │                           └─ lockedMarkStructureOn() → STRUCTURAL_MUTATION
  └─ lockStructureWrite() → STRUCTURAL_MUTATION

STABLE_EXCLUSIVE     ─ unlockStructure() → UNOWNED
STRUCTURAL_MUTATION  ─ lockedMarkStructureOff() → STABLE_EXCLUSIVE
STRUCTURAL_MUTATION  ─ unlockStructure() → UNOWNED, restoring even version
```

Structure ownership is non-reentrant. Acquiring a node already owned by the current thread throws `IllegalMonitorStateException`.

### Stable ownership

`lockStructureStable()` excludes every other structure owner but does not change `structureVersion`. Repair uses it to stabilize parent/current links and heights before deciding whether topology must change.

### Structurally marked ownership

`lockStructureWrite()` acquires exclusive ownership and makes `structureVersion` odd. Stable ownership can be promoted with `lockedMarkStructureOn()` and returned to stable ownership with `lockedMarkStructureOff()`.

Mark-on/off validate ownership and marking state. Incorrect state transitions fail immediately.

## Optimistic traversal

Insert traversal takes neither lock. It validates:

- even and unchanged `structureVersion`;
- expected parent-child direction and reverse parent pointer;
- `downRotationGeneration` for recovery candidates.

`structureVersion` identifies structural mutation intervals. `downRotationGeneration` detects that a candidate moved downward across a completed rotation.

Before publishing a child, insert acquires structurally marked ownership and repeats version/relation/edge validation.

## Value updates

For an existing key:

```java
synchronized (node.nodeValueLock) {
    node.value = valueUpdate.update(node.value);
}
```

This preserves exactly-once callback execution and prevents lost updates on the same node. It does not block structural ownership and does not change `structureVersion`.

## Repair and rotation

Repair retains its admission monitors and acquires resources in this order:

```text
synchronized(parent)
→ stable structure ownership(parent)
→ synchronized(current)
→ stable structure ownership(current)
→ mark parent/current structural when topology may change
→ structurally lock descendants required by rotation
```

The outer object monitors are retained because measurement showed they provide beneficial admission control before contenders enter the `nodeStructureLock` wait/notify protocol.

Rotation methods acquire no locks. Callers must own the complete structure neighborhood whose links or heights are modified.

## Progress and visibility

- Structural exclusion uses `wait()`/`notifyAll()` on `nodeStructureLock`.
- Interruption does not cancel acquisition; interrupt status is restored after acquisition.
- Value and topology fields are volatile for publication.
- No FIFO, starvation-freedom, bounded-retry, lock-free, or wait-free guarantee is established.

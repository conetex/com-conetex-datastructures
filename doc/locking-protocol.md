# `AvlTree2mfr2` write-locking protocol

## Source pin

- Source: `src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java`
- SHA-256: `317a79e6ffb14e1b37a3dcf5ac52da53b5227784462d20582800fc5bf18697be`
- Line endings: CRLF
- Analysis date: 2026-11-25

This revision no longer has a read-lock mode. `findInTree()` is a naive single-thread helper. Concurrent insertion uses optimistic traversal plus exclusive node-local write ownership for mutation and repair.

## Synchronization layers

1. **`nodeLock` monitor** protects write-owner bookkeeping.
2. **Node-local write ownership** excludes foreign writers on one node.
3. **`structureVersion`** invalidates optimistic structural snapshots.
4. **`downRotationGeneration`** detects downward node movement across completed rotations.
5. **`synchronized(node)` monitors** coordinate repair separately from `nodeLock`.
6. **Volatile links and metadata** publish topology, value, height, version, and generation changes.

The Java object monitor and `nodeLock` are distinct resources.

## Node-local ownership state

| Field | Meaning |
|---|---|
| `nodeLock` | Monitor serializing owner and hold-count changes. |
| `writeOwnerThread` | Current owner, or `null`; volatile for ownership queries. |
| `writeHoldCount` | Reentrant depth of the current owner. |
| `writeLockMarksStructure` | Whether current ownership is structurally marked. |
| `structureVersion` | Even outside structural mutation; odd during a marked period. |

Intended invariants:

- `writeOwnerThread == null` iff `writeHoldCount == 0`.
- Only the owner may release.
- Value-only ownership leaves `structureVersion` unchanged.
- Structural entry increments even to odd; structural exit increments odd to even.
- Promotion from value-only to structural mode increments exactly once.

## Acquisition modes

### Structural write: `lockWrite()`

`waitForWriteLock(true)` waits only while another thread owns the node. Ownership is reentrant. Outermost acquisition sets structural mode and increments `structureVersion`. Reentrant structural acquisition does not increment again unless it promotes an existing value-only period.

### Value-only write: `lockValueWrite()`

`waitForWriteLock(false)` obtains the same exclusive ownership without initially changing `structureVersion`. It is used for value replacement and the first stage of repair, where topology may not need to change.

### Structural promotion

`lockedMarkStructureOn()` converts already-held value-only ownership into a visible structural mutation period. `lockedMarkStructureOff()` ends that period while retaining ownership. Both rely on caller discipline and perform no ownership or state validation.

### Interruption

Blocking acquisition remembers `InterruptedException`, continues waiting until ownership is acquired, then restores the thread's interrupt status. Acquisition is not cancellable through interruption.

## Release

`unlockWrite()` decrements the reentrant count. Final release:

1. ends structural marking if active by incrementing `structureVersion`;
2. clears the structural flag;
3. clears the owner;
4. calls `notifyAll()` on `nodeLock`.

## Optimistic validation

Insert traversal does not own locks. It validates:

- even `structureVersion` values;
- unchanged numeric versions;
- bidirectional parent-child relations;
- expected child direction;
- `downRotationGeneration` for recovery candidates.

Even parity alone is insufficient: a complete mutation can begin and end between observations. Numeric equality detects that completed interval.

`downRotationGeneration` is complementary. A node moved down by rotation may later have a stable even version yet be an invalid old recovery anchor.

## Repair and rotation lock order

A repair iteration observes this order:

```text
monitor(parent)
→ value-write(parent)
→ monitor(current)
→ value-write(current)
→ mark parent/current structural when needed
→ write-lock direct children
→ write-lock heavy-child descendants
→ optionally write-lock inner-pivot descendants
```

Rotation methods acquire no locks. Their callers must hold the complete mutation neighborhood. Descendant locks are released by enclosing `finally` blocks; parent/current remain owned by the repair iteration until its cleanup.

## Publication and linearization candidates

- Existing-key update: volatile `value` assignment under value-only ownership.
- New child: assignment to `left` or `right` under structural ownership after commit-time validation.
- Empty tree: assignment to `rootroot.right` under sentinel structural ownership.
- Rotation: a multi-field transition, not one obvious Java-level atomic write; safety comes from ownership plus optimistic invalidation.

## Progress properties

Established:

- foreign-owner waits recheck the predicate after wakeup;
- ownership is reentrant;
- final release wakes all waiters;
- optimistic retry uses `Thread.onSpinWait()` and yields every 64 retries.

Not established:

- FIFO fairness;
- starvation freedom;
- bounded optimistic retries;
- global deadlock freedom across object monitors and node locks;
- lock-free or wait-free progress.

## Current boundaries

- No protocol-level read lock remains.
- `findInTree()` is not concurrent-safe and is outside the insert protocol.
- Delete remains outside the implemented concurrency design.
- General correctness depends on every topology mutation participating in structural versioning and generation maintenance.

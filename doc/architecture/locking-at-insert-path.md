# Locking along the insert lifecycle

> Start with [`architecture.md`](architecture.md). Repair semantics: [`repair-convergence.md`](repair-convergence.md). Constraints: [`KIs/known-issues.md`](KIs/known-issues.md).


## Status

Accepted Option A model after rollback of the failed lexical repair-ownership experiment. Final source hash pending upload of the committed post-cleanup Java file.

## Lifecycle

```text
optimistic descent
├─ existing key
│  └─ nodeValueLock → exactly-once update → release
└─ empty edge
   ├─ lockStructureWrite(target)
   ├─ commit-time validation
   ├─ publish child
   └─ repair
      ├─ synchronized(parent/current) admission
      ├─ lockStructureStable(parent/current)
      ├─ explicit-owner structural marking
      ├─ lock dynamic rotation descendants
      ├─ rebalance/rotate
      ├─ end marking, retain stable ownership
      └─ continuation analysis and release
```

## Optimistic descent

Traversal owns no lock. Stable even versions, bidirectional relations, and rotation generations validate observations. Interference causes local recovery or root restart.

## Existing-key update

Updates serialize through `nodeValueLock` only. They may overlap structural repair/rotation because topology changes preserve node identity and do not access value.

## Publication

The target acquires `lockStructureWrite()`, which establishes explicit non-lexical ownership and makes `structureVersion` odd. Insert validates version, relation, parent, and empty edge again before publication.

## Repair admission versus ownership

Repair enters lexical scopes:

```java
synchronized (parent) {
    parent.lockStructureStable();
    synchronized (current) {
        current.lockStructureStable();
        ...
    }
}
```

The two layers are not interchangeable:

- intrinsic monitors provide admission control;
- explicit stable ownership waits for and excludes structural owners whose ownership survives monitor exit.

The failed Stage 3 experiment removed stable ownership and showed why the bridge is required: monitor entry can succeed while another thread still owns an odd-version structural interval.

## Rebalance and rotation

When topology changes, repair calls the explicit-owner mark-on methods for parent/current, locks required descendants with `lockStructureWrite()`, performs the topology and height changes, and then marks parent/current even again.

Parent/current remain stable-owned after mark-off while repair calculates continuation. This allows optimistic traversal to resume without exposing continuation analysis to structural writers.

## Ownership map

| Work | Mechanism |
|---|---|
| Value update | `nodeValueLock` |
| Repair admission | `synchronized(parent/current)` |
| Stable repair view | `lockStructureStable()` |
| Publication | `lockStructureWrite()` |
| Mutation visibility | `structureVersion` parity |
| Rotation descendants | explicit structure ownership |
| Optimistic search | validation only |

## Final insert-path conclusion

No remaining lock component is unidentified baggage. The accepted structure protocol deliberately combines lexical admission with explicit, non-lexical ownership. The next work should evaluate performance of this final architecture rather than continue call-by-call lock removal.

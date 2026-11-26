# Locking along the insert lifecycle

## Source pin

`AvlTree2mfr2.java`, SHA-256 `63f993145f2f2fd71433f2ba9f322480b63ad86741e0887c5ad6f682c0e077fa`, analyzed 2026-11-26.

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
      ├─ object-monitor admission
      ├─ lockStructureStable(parent/current)
      ├─ mark structure if topology changes
      ├─ lock rotation neighborhood
      ├─ rebalance/rotate
      └─ unmark and release
```

## Optimistic descent

Traversal is lock-free in the ownership sense. Stable even versions, parent-child relations, and rotation generations validate the snapshot. Failure triggers local recovery or root restart.

## Existing-key branch

The value callback is serialized by `nodeValueLock` only. Structural repair can overlap the callback because it moves the same node object without changing its key/value identity.

This branch no longer sets `writeOwnerThread`, waits on `nodeStructureLock`, changes structural parity, or calls `notifyAll()`.

## New-key publication

The target acquires `lockStructureWrite()`, making its version odd. Under ownership the inserter revalidates target version, parent version/relation, and empty edge. Child-edge assignment is the publication/linearization candidate.

## Repair staging

Repair first obtains stable structure ownership of parent/current. This is exclusive but version-silent, allowing optimistic traversals to continue while repair only inspects topology or repairs height metadata.

Before topology changes, both nodes are promoted with `lockedMarkStructureOn()`. Descendants are acquired directly with `lockStructureWrite()`.

## Rotation

Rotation rewires volatile links, recalculates heights, and increments downward generations. Competing optimistic inserts detect overlap through odd/changed versions, relation failure, generation change, or commit-time validation failure.

## Important separation

| Work | Synchronization |
|---|---|
| Existing value update | `nodeValueLock` |
| Stable repair inspection | stable exclusive structure ownership |
| Child publication | structurally marked ownership |
| Rotation | multi-node structurally marked ownership |
| Optimistic search | validation only |

The value and structure domains deliberately overlap. The object monitors around repair remain an admission layer and are not equivalent to either node-local domain.

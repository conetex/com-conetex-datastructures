## Optimistic traversal and recovery

Optimistic traversal reads volatile topology without structure ownership. Correctness comes from validating versions, bidirectional relations, and historical movement before acting on a snapshot.

### Shared search phase (insert and find)

Insert and `findInTree` share one private search phase, `optimisticSearch`. It performs the descent, the validation and the recovery described below and reports one of two outcomes:

- **found:** `state.current` is the node holding the key;
- **missing:** the traversal state describes the validated empty edge (current node, its version, the comparison result that selected the edge). The tree is empty when the state has no current node; insert then publishes the first node below the root sentinel.

The traversal state records the validated snapshot, so the caller can continue from it. Insert revalidates it under stable ownership and publishes. If its publication validation fails, it resumes the search at the recovered anchor instead of restarting at the root; a restart at the root happens only when no anchor can be recovered.

`findInTree` returns the value of the found node, or `null` for a missing key. `findNodeInTree` exposes the node, which distinguishes a missing key from a key mapped to `null`. Find never takes structure ownership and never repairs. The value is read with a volatile read, so it observes the last completed replacement or atomic update of that node ([value-semantics.md](value-semantics.md)). It makes no statement about concurrent inserts of other keys that complete after the search validated its snapshot.

### Snapshot contract

A usable traversal step requires all of the following:

- the observed structural versions are even and unchanged;
- the parent still points to the expected child;
- the child still points back to that parent;
- the retained recovery anchor has not moved downward since it was recorded.

Failure causes local recovery from a validated anchor or restart at the root. Measured rates are low: at most 0.0003 parent/edge retries per insert, and at most 0.02 root restarts per 1000 inserts even with 64 threads or a slow value factory (`../branches/011-optimize`).

### Why `structureVersion` is not enough

`structureVersion` answers whether topology changed during a sampled mutation interval. After mutation finishes, parity becomes even again. A node can therefore be stable now but occupy a different ancestry position than when an insert retained it.

#### Why optimistic recovery needs downRotationGeneration

A downward rotation can invalidate the positional meaning of a retained node even after structural versions are even again.

```mermaid
sequenceDiagram
    participant I as Optimistic insert
    participant R as Repair/rotation
    participant N as Retained node

    I->>N: record recovery anchor and generation g
    R->>N: rotate N downward
    R->>N: increment downRotationGeneration to g+1
    R-->>I: mutation completes, versions are even again
    I->>N: validate generation
    N-->>I: g+1 != g, anchor rejected
```

Version parity protects **mutation-time stability**. The generation protects the **historical ancestry assumption** carried by a recovery anchor. Neither mechanism proves AVL balance or repair completion.

The generation is raised for every node whose key range shrinks in a rotation: the rotated node, and in a double rotation also the heavy child, which becomes a child of the pivot. Nodes that move up or are transferred keep their range and their generation.

#### Why stable topology does not imply repaired metadata

The following facts are independent:

```mermaid
flowchart TD
    A[Topology stable]
    B[Stored height correct]
    C[Node balanced]
    D[Repair obligation complete]

    A -. does not imply .-> B
    A -. does not imply .-> C
    A -. does not imply .-> D
```

Publication can make a descendant reachable before height propagation reaches every ancestor. Repair can also encounter overlapping work. An even `structureVersion` therefore permits optimistic topology reads, but readers must not infer metadata convergence from it.
### Publication validation

At an empty edge, insert temporarily leaves the read-only optimistic mode and acquires stable, version-silent ownership of the target. It then:

1. revalidates the unchanged version, the live parent relation, and the empty edge;
2. creates the value exactly once;
3. marks the target odd only while it writes the child pointer.

A failed validation therefore releases ownership without changing the version, and traversals through the target are not invalidated while the value factory runs. This commit is the narrow insert-side exception to repair priority.

### What an odd version means (invariant I2)

Since branch 011, a node's `structureVersion` is odd exactly while its child pointers are written (publication, rotation) or its `downRotationGeneration` is raised. Plain stable ownership never changes the version: repair inspection, height correction, descent, rotation-input validation, and the value factory.

Heights and `parent` fields need no marking:

- optimistic readers do not use heights;
- a `parent` change of a transferred subtree is always accompanied by a child-pointer change of its old parent, which is marked.

An earlier attempt to mark only pointer writes (2026-10-24) produced a balance error and was reverted. It predates the KI001 fix, which addressed the same failure class.

The 011 implementation passed these checks:

- the interleaving suite;
- 100 runs of `a1_concurrentMapInsertSharedQueueHighParallelFastMulti3` per step;
- test hooks that assert the marks of all nodes whose child pointers change.

See [ADR](../ADRs/ADR002-structural-marking-only-for-pointer-writes.md).

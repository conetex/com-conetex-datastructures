## Optimistic traversal and recovery

Optimistic insert traverses volatile topology without structure ownership. Correctness comes from validating versions, bidirectional relations, and historical movement before acting on a snapshot.

### Snapshot contract

A usable traversal step requires all of the following:

- the observed structural versions are even and unchanged;
- the parent still points to the expected child;
- the child still points back to that parent;
- the retained recovery anchor has not moved downward since it was recorded.

Failure causes local recovery from a validated anchor or restart at the root.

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

At an empty edge, insert temporarily leaves the read-only optimistic mode and acquires structurally marked ownership of the target. It then revalidates the version, live parent relation, and empty edge before publishing. This commit is the narrow insert-side exception to repair priority.

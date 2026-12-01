## Repair convergence

Repair converges shared live state after publication; it is not a sequential AVL unwind owned exclusively by its originating insertion.

### Where repair starts

Publication makes repair necessary only if the publication target's height changes (see next section). The inserting thread still owns the target after publishing. It releases the target and starts repair **at the target**, not at the fresh leaf. The leaf is trivially consistent, and a seed iteration there would only transfer responsibility to the target.

```mermaid
flowchart BT
    N[new leaf] -.->|no seed iteration| T[publication target: height changed]
    T -->|height changed: ascend| P[parent]
    P -->|consistent and unchanged| S((stop))
    P -->|changed or rotated| G[higher ancestor]
```

Other entry points (`repairNodeForTest`, stress-test repair threads) start at the given node. The fresh node was unreachable before publication, so no other insert could already own or block it.

### When publication starts repair

Adding the first child changes the publication parent's actual height from `1` to `2` and may affect every ancestor. Full repair therefore starts.

Adding a second leaf to a parent that already has one leaf normally leaves the parent's height at `2`. That case starts no repair. This is a safe early-start optimization because it is decided at the validated publication edge, not inferred later from a locally stable repair snapshot.

The decision compares the target's computed and stored height after publication. If an in-flight repair has already raised the other child's stored height, the second leaf changes the target's height as well, and full repair starts. Updating the height locally without repair would drop the obligation towards the target's parent.

### Responsibility transitions

| Target | Meaning |
|---|---|
| `null` | obligation complete (local stop, or early stop at the first unchanged ancestor) |
| same node | retry after concurrent relation/topology change |
| live parent | ascend |
| invalid child or grandchild | descend and repair an unsafe rotation input first (defers the current obligation) |

### Why repair sometimes moves downward

Rotation assumes that the heavy child, and for a double rotation the inner pivot, is locally usable. Concurrent publication or overlapping repair can leave such a node reachable but temporarily unbalanced or height-inconsistent.

```text
current is left-heavy
        |
        v
inspect heavy child
   | valid                 | invalid
   v                       v
rotate safely       transfer responsibility downward
                            |
                            v
                    repair child/pivot first
```

Rotating through an invalid premise may preserve or amplify corruption. Descent is therefore prerequisite repair and responsibility transfer, not ordinary traversal and not an attempt to keep each thread on only its own insertion path.

### Termination: stop at the first unchanged ancestor

A locally balanced node with matching stored and computed height is **not by itself** a termination proof (KI003). It can coexist with an outstanding obligation elsewhere in the involved topology. The failed unchanged-height experiment lost such obligations through leaks.

Branch 011 closed the leaks. Repair now stops at a node that is consistent and unchanged only if all three **run conditions** hold:

| Condition | Meaning | Prevents |
|---|---|---|
| changed | the run has already written a height or rotated | stop at the seed or at an untouched start node |
| ascended | the previous iteration ascended to this node | stop after a retry or after continuing to a new local root (L5) |
| not deferred | no descent to an invalid rotation input and no retry after a rotation | losing the postponed `current` (L4) or the outer parent (L3) |

- A deferred obligation makes the rest of the run behave as before: it continues to the root.
- The conditions are three local booleans in `rebalanceRepairWithWriteLocksImpl`. No obligation stack is needed, because open obligations always lie on the cursor's ancestor path.
- The publication-side leaks L1 (second-child height change) and L2 (height written before a descent) are closed in the code.

**Invariant I4:** Whoever writes a node's height or child pointers checks that node's parent under lock or continues there. A run therefore discharges exactly the obligations it carries. Foreign obligations are carried by the runs that created them.

The rule assumes insert-only operation, where heights only grow (KI005). It does not heal trees that were broken before any publication (KI006). Tests with such trees enable the conservative mode via the protected hook `earlyRepairExitAllowed()`.

Rationale and alternatives: [ADR-early-repair-termination.md](../ADRs/ADR003-early-repair-termination.md).

### Review invariant

Every iteration discharges its obligation or transfers it to an explicit target. No branch may silently discard responsibility because one local predicate appears stable. Every new writer of heights or child pointers must keep I4, and the run conditions must not be simplified.

## Repair convergence

Repair converges shared live state after publication; it is not a sequential AVL unwind owned exclusively by its originating insertion.

### Why repair starts at the published leaf

The fresh leaf is the first repair-responsibility target. Its own stored height is already correct, but publication changed the parent edge from an empty subtree of height `0` to a leaf of height `1`. The seed iteration therefore transfers responsibility to the parent instead of treating unchanged leaf height as completion.

```mermaid
flowchart BT
    N[new leaf: height 1] -->|seed transfers responsibility| P[publication parent]
    P -->|if work remains| G[live parent]
    G -->|continue as selected| H[higher ancestor]
```

Starting at the leaf gives repair one uniform loop entry and one responsibility-transfer model. The fresh node was unreachable before publication, so no other insert could already own or block that node.

### Why only-child publication starts full repair

Adding the first child changes the publication parent's actual height from `1` to `2` and may affect every ancestor. Full repair therefore starts.

Adding a second leaf to a parent that already has one leaf normally leaves the parent's height at `2`. That case starts no repair. This is a safe early-start optimization because it is decided at the validated publication edge, not inferred later from a locally stable repair snapshot.

The decision compares the target's computed and stored height after publication. If an in-flight repair has already raised the other child's stored height, the second leaf changes the target's height as well, and full repair starts. Updating the height locally without repair would drop the obligation towards the target's parent.

### Responsibility transitions

| Target | Meaning |
|---|---|
| `null` | obligation complete |
| same node | retry after concurrent relation/topology change |
| live parent | ascend |
| invalid child or grandchild | descend and repair an unsafe rotation input first |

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

### Why local stability is not a termination proof

A locally balanced node with matching stored/computed height can coexist with an outstanding obligation elsewhere in the involved topology. The failed unchanged-height early-exit experiment left stale heights and large balance errors because repair discarded shared convergence work.

Repair ends only when no target remains or the cursor exits above the root sentinel. Local height equality, local balance, one completed single/double rotation, or insertion direction is never a standalone proof.

### Review invariant

Every iteration discharges its obligation or transfers it to an explicit target. No branch may silently discard responsibility because one local predicate appears stable.

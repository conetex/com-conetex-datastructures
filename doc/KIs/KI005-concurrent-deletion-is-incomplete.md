# KI005: deletion is incomplete


**Status:** Open; outside insert/repair scope.

`deleteRecursiveNEW` is a placeholder and is not covered by the documented insert/repair guarantees.

**Note (branch 011):** Several insert-side arguments now assume insert-only operation; deletion needs its own argument for each:

- Early repair termination stops at the first ancestor whose height is unchanged. This is sound because stored heights only grow and each insert needs at most one rotation. Deletion can shrink heights and may need several rotations per operation.
- Invariants I2 (marking only around child-pointer writes) and I4 (repair obligation) must be re-validated for every deletion pointer write.
- Optimistic traversal assumes stable node identity without retirement.

See [ADR-early-repair-termination.md](../ADRs/ADR003-early-repair-termination.md).

## Entry template

```text
## KI-AVL-NNN: title
Status:
Symptom:
Wrong intuition:
Cause:
Rule / consequence:
Regression test:
References:
```

## Value semantics

The tree exposes two existing-key operations because replacement and atomic read-modify-write require different concurrency contracts.

### Why value and structure operations may overlap

Rotations preserve node identity and never change a node's key/value meaning. Structural repair rewires links and heights; value operations replace the volatile value reference. The two domains may therefore overlap on the same node.

```text
node identity
├─ structure domain: parent, left, right, height, rotation
└─ value domain: volatile value + lazy nodeValueLock
```

This separation protects assignment and atomic update of the value reference. It does not make arbitrary mutation inside a user-provided mutable `V` thread-safe. The design also relies on the current absence of concurrent deletion because deletion would complicate node lifetime.

### Why replacement and atomic update have different ordering

`insertOrReplace` does not inspect the old value. It creates a replacement and performs a volatile assignment without `nodeValueLock`. Concurrent replacements are last-write-wins.

`insertOrUpdate` applies `ValueUpdate.update(existingValue)` exactly once while holding the node-local value-update monitor. Same-node atomic updates do not overlap and cannot lose increments or accumulator steps.

```mermaid
flowchart TD
    K{Existing key?}
    K -->|replace| R[create new value]
    R --> W[volatile assignment]
    K -->|atomic update| L[acquire lazy nodeValueLock]
    L --> U[call update existing value exactly once]
    U --> A[assign result and release]
```

Replacement intentionally does not join the atomic-update serialization order. A concurrent replacement and update may finish with the replacement value, the update result based on the pre-replacement value, or the update result based on the replacement value, depending on the actual read and volatile-write order. Callers requiring counters, accumulation, or other old-value-dependent semantics must use `insertOrUpdate`.

### Why the value-update lock remains

The tree does not control `V` or `ValueUpdate`. A callback may be stateful, mutate its argument, perform side effects, or return different values for the same input. A CAS retry loop could therefore invoke the callback more than once or expose mutations from a failed attempt. The lazy per-node monitor preserves exactly-once semantics and is allocated only when atomic update is first used.

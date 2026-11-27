# Repair continuation and early-exit analysis

## Purpose

The optimization goal is to stop insertion-triggered AVL repair as soon as the insertion can no longer affect an ancestor.

This document analyzes how the current repair loop chooses between four outcomes:

```text
STOP
ASCEND
RETRY_CURRENT
DESCEND
```

The analysis deliberately precedes instrumentation and production changes. Its first task is to distinguish classical insertion propagation from conservative concurrent recovery.

## Source scope

The analysis is based on the current repair implementation available for `AvlTree2mfr2.java`, source SHA-256:

```text
211c8b415c50a8940ba28321605171ea06d035fe1464c7878d64cf7dae655f92
```

Later value-lock and replacement/update commits did not intentionally change the repair lifecycle. Before writing a production patch, repeat the line-level review against the latest file on `perf/repair-continuation` and replace this hash.

## Classical insertion invariant

For ordinary sequential AVL insertion, an ancestor can only be affected through a change in the externally visible height of its child subtree.

Therefore:

```text
repaired child-subtree height unchanged
→ ancestor balance unchanged
→ ancestor height unchanged
→ no higher ancestor can be affected by this insertion
→ repair may stop
```

This is the key early-exit theorem.

A rotation often restores the affected subtree to its pre-insertion height, which also permits upward repair to stop. However, this implementation is more general than a simple sequential insertion repair: it can encounter stale heights, changed relationships, and locally invalid heavy children. The theorem may be used only when the repaired subtree and propagated height are identified reliably.

## Current loop structure

`rebalanceRepairWithWriteLocksImpl(current)` loops while `current` is non-null and not above the root:

```text
repairLocalIteration(current, incomingDirection)
→ LocalRepairResult(nextToBalance, previousParent, localRebalanceWasExecuted, descending)
→ selectRepairContinuationDirection(...)
→ current = nextToBalance
```

The loop stops only when `nextToBalance == null` or the cursor becomes the over-root sentinel.

`incomingRepairDirection` tracks whether the preceding cursor was observed as the next node's left or right child. A descending result resets the direction to `NONE`.

## Current result model

```java
LocalRepairResult(
    Node nextToBalance,
    Node previousParent,
    boolean localRebalanceWasExecuted,
    boolean descending)
```

Only `nextToBalance` and `descending` directly control the loop. `previousParent` and `localRebalanceWasExecuted` are useful to hooks/tests, but the result does not explicitly state:

- whether the repaired subtree height changed;
- whether upward propagation is complete;
- whether the iteration was a normal insertion-path step or recovery work;
- whether a rotation restored the subtree's former height;
- why continuation was selected.

Consequently, continuation is reconstructed indirectly from live post-rebalance nodes.

## Phase 1: relation acquisition and retry

Each iteration derives `parent` from live `current.parent`, enters `synchronized(parent)`, acquires stable structure ownership, validates the direct relation, then repeats the process for `current`.

If the relation is invalid after locking parent or current, the local method returns `null` to its parent wrapper, which retries the same logical iteration after deriving a fresh parent.

This is not upward propagation. It is:

```text
RETRY_CURRENT
```

An early-exit optimization must not confuse relation retry with completion.

## Phase 2: pre-rebalance fast path

The iteration computes:

```java
actualCurrentHeight = max(height(left), height(right)) + 1;
actualCurrentBalance = height(left) - height(right);
```

It then takes the fast path when:

```java
actualCurrentHeight < 3
|| (
    actualCurrentHeight == current.height
    && balance is within [-1, 1]
)
```

If the stored height differs, it recalculates it, then returns:

```java
new LocalRepairResult<>(parent, null, false, false)
```

### Case A: balanced and height unchanged

Condition:

```text
actualCurrentHeight == current.height
and current balanced
```

Classical AVL reasoning says propagation can stop. The child subtree presented to `parent` has not changed height.

But the current implementation returns `parent`, which means:

```text
ASCEND
```

This is the clearest candidate for an earlier stop.

### Case B: `actualCurrentHeight < 3`

This branch combines several subcases:

- leaf, actual height 1;
- one-level internal node, actual height 2;
- stored height already correct;
- stored height stale and corrected.

If stored height is unchanged, classical propagation can stop.

If stored height changes, upward propagation may be required.

The current combined condition does not expose this distinction in the result. It always returns `parent`.

### Preliminary finding 1

The current fast path appears to miss an obvious early exit:

```text
balanced + actual height equals stored height
→ return STOP rather than parent
```

This should be verified against the latest source and the concurrency rationale, but it does not depend on a rotation proof.

## Phase 3: local rebalance

If the fast path does not return, parent and current are structurally marked, and `lockChildrenAndRebalance(...)` is invoked.

The helper can return:

- `descendTo != null`: a heavy child is itself locally invalid and must be repaired first;
- `null`: no descent requested; height repair or rotation completed locally.

Afterward, parent/current are marked stable again.

## Phase 4: post-rebalance continuation reconstruction

The code recalculates `current` height and balance and then chooses `nextToBalance`:

1. `descendTo != null` → descend;
2. current still height-inconsistent or unbalanced → retry current;
3. current's live parent inconsistent/unbalanced → use current parent;
4. original parent inconsistent/unbalanced → use original parent;
5. otherwise → stop.

This is a conservative repair scan across up to three nodes:

```text
current
→ current.parent
→ original parent
```

It is not simply classical upward insertion propagation.

## Continuation case table

| Current condition/result | Current action | Current continuation | Semantic category | Early-exit confidence |
|---|---|---|---|---|
| Parent/current relation invalid after lock | release and retry | fresh live parent | `RETRY_CURRENT` | none |
| Balanced, stored height unchanged | no mutation | parent | currently `ASCEND` | **high stop candidate** |
| Height below 3, stored height unchanged | no mutation | parent | currently `ASCEND` | **high stop candidate** |
| Height below 3, stored height corrected | write height | parent | `ASCEND` | keep |
| Balanced, stored height corrected | write height | parent | `ASCEND` | keep |
| Heavy child invalid | return heavy child | child | `DESCEND` | keep |
| Rebalance returns, current still invalid | retry current | current | `RETRY_CURRENT` | keep |
| Current stable, live current parent invalid | repair current parent | current parent | recovery/ascend | analyze |
| Current/current-parent stable, original parent invalid | repair original parent | original parent | recovery/ascend | analyze |
| All checked nodes stable | none | null | `STOP` | already present |

## Why `actualCurrentHeight == current.height` is promising

The iteration holds stable ownership of both current and parent while evaluating the condition. Under the normal insertion-propagation interpretation:

```text
current's child topology is stable
+ computed current height equals stored current height
+ current is balanced
```

The insertion has not changed the height current presents to parent. No ancestor can become newly unbalanced because of this insertion.

The current code nevertheless ascends to parent.

### Concurrency concern

Another operation may have changed parent or a sibling before this iteration acquired its locks. However, this repair call should not automatically assume responsibility for every unrelated latent inconsistency above current.

The critical design question is:

> Is this repair loop intended to repair only the causal insertion path, or to opportunistically repair any inconsistency found nearby?

If its contract is causal insertion repair, the early stop is valid and desirable.

If its contract is general local healing, ascending despite unchanged propagated height may be intentional.

The code's conservative post-rebalance scan suggests some general-healing behavior has entered the implementation. We need to separate correctness obligations from opportunistic repair.

## Rotation cases

### Classical expectation

For insertion-induced AVL imbalance, a correct single or double rotation typically restores the repaired subtree's height to its pre-insertion height. Upward propagation can then stop.

### Current implementation complication

`lockChildrenAndRebalance(...)` can also:

- detect an invalid heavy child and descend;
- repair stale heights;
- operate after concurrent relation changes have forced retries;
- return into a post-rebalance scan that checks multiple live nodes.

Therefore, the implementation cannot yet use a blanket rule:

```text
rotation happened → stop
```

without proving that the rotation is an ordinary insertion rotation and that no recovery condition remains.

### Missing information

The helper currently returns only `descendTo`. A `null` return conflates:

- no rotation needed, height repaired;
- single rotation completed;
- double rotation completed;
- rebalance completed with a particular new subtree root;
- no descent needed for another reason.

That prevents a precise caller-level termination rule.

## Proposed semantic result vocabulary

Before changing control flow, model the local result explicitly. Conceptually:

```text
STOP_HEIGHT_UNCHANGED
ASCEND_HEIGHT_CHANGED
RETRY_RELATION
RETRY_CURRENT_INVALID
DESCEND_INVALID_CHILD
ROTATED_HEIGHT_RESTORED
ROTATED_PROPAGATE
```

This need not become an enum immediately. It is the vocabulary needed to prove each path.

A future result might carry:

```java
record LocalRepairResult(
    Node next,
    Continuation continuation,
    Node previousParent,
    boolean localRebalanceExecuted
) {}
```

The first implementation should remain smaller than this if one condition can be proven independently.

## Recommended first production experiment

Do not redesign the result model first.

Start with the narrow fast-path condition:

```text
current balanced
and actualCurrentHeight == current.height
```

Change its continuation from:

```text
nextToBalance = parent
```

to:

```text
nextToBalance = null
```

Keep the existing ascent when stored height was corrected.

Because the current branch combines low-height and unchanged-height cases, split the condition visibly:

```text
if balanced and height unchanged:
    STOP
else if low-height and stored height differs:
    recalculate and ASCEND
...
```

The exact patch must be built against the latest uploaded source, not this older source snapshot.

## Required correctness argument for experiment 1

The patch is valid only if all are true:

1. current's structure is stable while height/balance are calculated;
2. current is balanced;
3. computed height equals stored height;
4. repair is responsible for propagation caused by the insertion, not arbitrary ancestor healing;
5. no pending `descending` recovery state requires revisiting an ancestor;
6. stopping does not skip required release, marking, or hook behavior.

Items 4 and 5 require special review of `incomingRepairDirection` and tests that exercise descent/recovery.

## Test plan for experiment 1

### Existing gates

```powershell
mvn -Dtest=AvlTreeConcurrencyInsertTest test
```

At this behavior-changing checkpoint, also run the deterministic interleaving and rotation-related tests, or the full suite if convenient.

### Targeted tests to add if absent

1. **Height unchanged stops:** construct an insertion where the first inspected ancestor remains at the same height and prove no higher repair hook occurs.
2. **Height changed ascends:** construct an insertion that increases subtree height without rotation and prove parent repair still occurs.
3. **Rotation still completes:** all LL/LR/RR/RL insertion forms remain valid.
4. **Descent recovery unaffected:** invalid-heavy-child test still descends rather than stopping.
5. **Concurrent sibling activity:** ensure repair does not leave stored heights/balance invalid when another insertion changes nearby topology.

Use existing hooks rather than introducing production counters where possible.

## Benchmark hypothesis for experiment 1

Primary scenario:

```text
parallel-create
```

Secondary:

```text
single-create
```

Negative controls:

```text
parallel-replace
parallel-atomic-update
```

Expected signature:

- create improves if unnecessary ancestor iterations are common;
- existing-key scenarios remain neutral;
- benefit may be larger for low-collision creation because most operations publish a node and initiate repair.

Use adjacent resolved commit hashes and duplicate entries.

## Second analysis step after experiment 1

If the narrow early exit is correct and beneficial, analyze rotation return semantics.

Questions:

1. Which exact rotation was performed?
2. What was the repaired subtree height before insertion-triggered growth?
3. What is the resulting subtree root?
4. Is the resulting subtree height known to be restored?
5. Was the operation normal insertion propagation or recovery of stale/concurrent state?
6. Can `lockChildrenAndRebalance` return a propagation fact directly?

Only then consider stopping immediately after ordinary insertion rotation.

## Instrumentation policy

Do not add broad instrumentation yet.

If experiment 1 is neutral and we need to know why, add only counters that distinguish:

```text
fast-path height unchanged
fast-path height corrected
local rotation completed
invalid-heavy-child descent
post-rebalance retry current
post-rebalance ascend parent
post-rebalance stop
```

Keep diagnostics outside persistent per-node state and remove them before benchmark candidates.

## Conclusions

1. The current repair loop already stops when post-rebalance checks find current, its live parent, and the original parent stable.
2. Before rebalance, it appears to ascend even when current is balanced and its computed height equals its stored height.
3. That is the strongest low-risk early-exit candidate.
4. Rotation-based early exit is potentially more valuable but requires richer semantic information than the current `descendTo` return provides.
5. Concurrent recovery behavior must be separated from classical insertion propagation before applying broad sequential AVL termination rules.
6. The next production patch should target only the proven balanced-plus-height-unchanged fast path.

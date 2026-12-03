## Tree structure and stable node identity

This document explains why the concurrent tree uses a sentinel, stable node objects, and bidirectional parent/child links.

### Why the tree uses a self-parented root sentinel

`rootSentinel` is structural infrastructure, not a map entry. Its right child is the real root and its parent points to itself.

```text
rootSentinel (sentinel, parent == self)
    \
     real root
      /   \
   entries ...
```

The sentinel gives the real root an ordinary, lockable parent. First-root publication, root replacement during rotation, upward repair, and stopping above the root can therefore use the same parent/child protocol as every other level. Without the sentinel, root publication and root rotation would need a separate global-root algorithm and separate synchronization rules.

```mermaid
flowchart TD
    S[rootSentinel sentinel] -->|right| R[real root]
    R --> L[left subtree]
    R --> Q[right subtree]
    S -->|parent| S
```

### Why rotations preserve node identity

Rotations rewire node objects; they do not swap keys and values between objects. A node therefore continues to represent the same logical entry before and after a rotation.

Stable identity is required because:

- the node-local value-update monitor must stay attached to the same logical entry;
- optimistic recovery anchors refer to nodes that may move without ceasing to exist;
- parent references can describe the node's new live ancestry;
- value updates may overlap structural repair because rotation changes topology, not entry identity.

```text
before rotation                 after rotation

      A                                  B
     / \                                / \
    x   B        objects move          A   y
       / \      links are rewired     / \
      m   y                          x   m

A still represents A; B still represents B; m stays the same subtree object.
```

### Why nodes keep a parent reference

Repair starts at the newly published leaf and must move through the **current** topology. An insertion-time path stack is insufficient because concurrent rotations can change ancestry after optimistic descent or while repair is running. `current.parent` lets each iteration rediscover the live predecessor instead of trusting a stale historical path.

The reverse link is also part of validation. An edge is accepted only when the parent points to the child and the child points back to the same parent. Rotations update both directions inside one protected structural mutation.

```mermaid
flowchart LR
    P[parent] -->|left or right| C[child]
    C -->|parent| P
    P -. both directions must agree .-> C
```

Without the parent field, the implementation would need a different algorithm for stable ancestry discovery, repair continuation, reconnecting rotated subtrees, and detecting stale relationships. Removing the field is therefore an algorithm redesign, not a local memory optimization.

### Why every sampled relation is revalidated after blocking

Reading a reference and later acquiring the referenced node's lock are separate events. Another rotation may change the edge between those events.

```text
Thread A                         Thread B
read current.left = X
                                 rotate; current.left = Y
lock X
revalidate current.left == X  -> false, discard and retry
```

Locks stabilize the nodes that were actually acquired; they do not retroactively prove that a previously sampled edge is still live. Every blocking acquisition is therefore followed by relation validation before the node is used as a publication or rotation input.

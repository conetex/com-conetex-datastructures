# KI001: invalid rotation input under concurrent repair


**Status:** Fixed; regression-sensitive.

**Symptom:** Residual balance errors, including nodes with correct stored height but invalid balance.

**Wrong intuition:** Repair follows only its own insertion and may stop after unchanged height or one rotation.

**Cause:** Concurrent publication or rotation can leave a heavy child or inner grandchild temporarily invalid. Rotating through it uses an invalid premise and can lose repair responsibility.

**Rule:** Validate rotation inputs under lock. If invalid, transfer responsibility downward and repair the input first. Same-node retry and conservative continuation are correctness mechanisms.

**References:** `../../repair-convergence.md`, historical KI-AVL-001 documents, rotation-interleaving tests.

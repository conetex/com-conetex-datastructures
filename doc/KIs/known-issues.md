# Known issues and hard-earned constraints

This is the central index. Full explanations live in one file per issue.

| ID | Status | Summary |
|---|---|---|
| [KI001](solved/KI001-invalid-rotation-input-under-concurrent-repair.md) | Fixed; regression-sensitive. | invalid rotation input under concurrent repair |
| [KI002](KI002-lazy-value-lock-initialization-uses-node-monitor.md) | Accepted design debt. | lazy value-lock initialization uses the node monitor |
| [KI003](KI003-local-stability-is-not-repair-termination-proof.md) | Guardrail from rejected experiment. | local stability is not a termination proof |
| [KI004](KI004-parallel-create-benchmark-has-fast-slow-regimes.md) | Open measurement issue. | `parallel-create` benchmark regimes |
| [KI005](KI005-concurrent-deletion-is-incomplete.md) | Open; outside insert/repair scope. | deletion is incomplete |

## Adding an issue

Create `KINNN_descriptive-kebab-name.md` and add one row above. Keep this index concise; the issue file owns the explanation, tests, and references.

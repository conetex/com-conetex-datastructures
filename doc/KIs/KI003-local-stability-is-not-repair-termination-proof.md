# KI003: local stability is not a termination proof


**Status:** Guardrail from rejected experiment.

`repair-early-exit-on-unchanged-height.patch` caused stale heights and severe residual imbalance. Do not stop based only on local height, balance, one rotation, or insertion direction; require proof that all involved responsibility was discharged or transferred.

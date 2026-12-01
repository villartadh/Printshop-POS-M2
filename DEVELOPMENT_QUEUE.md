# M2 autonomous development queue

## Active product delivery — 2026-12-01

- Governing USDM v1.2 and owner-approved product correction: AGENTS.md; six operational milestones: FEATURE-MATRIX.md. Historical checkpoints are preserved in Git at prior tree d9141e6 and candidate 3ec71b1; do not recreate the historical ledger in each commit.
- Verified integrated develop: 9fa707b0f564d7c0900ce67eb64b1012d128f935 (software 46551461799/Android 46551461943). PR #23 parent 1813e652b6ce2086e5b6a062466f868d9236e8fb passed software 46593496286 and Android 46593496268, including customer management.
- Coherent ordinary credit/collections candidate: share authenticated fixture/ordinary transaction implementation behind explicit database scope guards; native credit customer selection, partial/unpaid review, durable stage/apply/cancel and exact recovery, debtor search and collection review. Installed synthetic scenarios cover partial/full collection, unpaid cash invariance, cancellation and recovered requests. Host credit 75 and receivable 35 checks plus shared drawer 744 pass; installed assertions NOT RUN locally. Fresh exact CI required.
- Next after exact gates: integrate scoped cashier milestone if complete; ordinary receipts, jobs, expense/report workflows, then cross-platform integration and feature parity. No duplicate training feature implementations.
- Known external gates: physical Windows DPI, Android/tablet, printer, fiscal review; no production data or promotion. Hourly sole scheduler retained; no verified event wake-up or production write fence. Issue #14 records exact CI and next action; prior incident evidence remains in Git history and issue #14.

# M2 autonomous development queue

## Active product delivery — 2026-12-01

- Governing USDM v1.2 and owner-approved product correction: AGENTS.md; six operational milestones: FEATURE-MATRIX.md. Historical checkpoints are preserved in Git at prior tree d9141e6 and candidate 3ec71b1; do not recreate the historical ledger in each commit.
- Verified integrated develop: 9fa707b0f564d7c0900ce67eb64b1012d128f935, software 46551461799, Android 46551461943. PR #23 parent d9141e6ad04e97a2a30404a3ff6d276813da3255 passed software 46589214380 and Android 46589214375.
- Coherent customer-directory candidate supersedes detached API-only 3ec71b1: owner-only ordinary customer APIs and native create/edit/search/archive/restore/revision history, installed synthetic operational scenarios and authorization checks. Host drawer 744 and customer 32 checks PASS; new installed tests not yet run. Exact candidate Windows/Linux/Android CI required.
- Next after exact gates: consolidate ordinary credit checkout and collection workflows with operator screens and end-to-end synthetic tests, then receipts, jobs, expenses/report parity. No duplicate training feature implementations. Merge completed scoped features only after exact CI and current base verification.
- Known external gates: physical Windows DPI, Android/tablet, printer, fiscal review; no production data or promotion. Hourly sole scheduler retained; no verified event wake-up or production write fence. Issue #14 records exact CI and next action; prior incident evidence remains in Git history and issue #14.

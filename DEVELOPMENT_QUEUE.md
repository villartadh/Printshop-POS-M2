# M2 autonomous development queue

## Active product delivery — 2026-12-01

- Governing USDM v1.2 and owner-approved product correction: AGENTS.md; six operational milestones: FEATURE-MATRIX.md. Historical checkpoints are preserved in Git at prior tree d9141e6 and candidate 3ec71b1; do not recreate the historical ledger in each commit.
- Integrated PR #23 cash/credit/collections into develop b7c41299dae04e6d81e44674436aaf1c9d3f68a6; exact feature gates 46605091146 and 46605091164 passed. Integrated software 46649906942 passed; integrated Android 46649906955 was still running when this receipt candidate was prepared.
- Ordinary receipt candidate: reuse authenticated journal queries with explicit scope, cash and credit history after shift close, immutable original payment snapshots, non-tax preview and Android PDF/print handoff. Regression assertions cover cancelled/foreign-scope access, post-collection original balance, and UI preview; local diff checks only (JDK/SDK absent). Exact hosted gates required before integration.
- Next after receipts pass: ordinary jobs, expenses/reports, cross-platform integration and feature parity. Do not repeat training implementations or accepted cash/credit work.
- Known external gates: physical Windows DPI, Android/tablet, printer, fiscal review; no production data or promotion. Hourly sole scheduler retained; no verified event wake-up or production write fence. Issue #14 records exact CI and next action; prior incident evidence remains in Git history and issue #14.

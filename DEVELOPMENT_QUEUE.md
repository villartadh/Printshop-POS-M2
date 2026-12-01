# M2 autonomous development queue

## Active product delivery — 2026-12-01

- Governing USDM v1.2 and owner-approved product correction: AGENTS.md; six operational milestones: FEATURE-MATRIX.md. Historical checkpoints are preserved in Git at prior tree d9141e6 and candidate 3ec71b1; do not recreate the historical ledger in each commit.
- Integrated PR #23 cash/credit/collections into develop b7c41299dae04e6d81e44674436aaf1c9d3f68a6; exact feature gates 46605091146 and 46605091164 passed. Integrated software 46649906942 passed; integrated Android 46649906955 was still running when this receipt candidate was prepared.
- Receipt workflow published 1aa7fd366ca81acd27336451ce1c53bab0f6ba79: software 46656039766 passed; Android 46656039723 still running during preparation.
- Ordinary sale-linked production candidate: shared authenticated scope adapters, receipt-linked job creation and paginated job list, explicit reviewed status transitions, original event history and live outstanding-payment release guard. Installed scenario covers credit settlement before release; local diff check only (JDK compiler/SDK absent). Exact hosted gates required.
- Production job candidate 99d88129adb2a30dfbe531c31860681e8ead8bc0 published; exact software 46665821102 and Android 46665821104 pending.
- Ordinary expense and owner-report candidate: staged/recovered/apply/cancel drawer expenses, exact request history, owner-only daily/weekly/monthly financial summaries, service net sales and shift variance. Installed assertions cover pending recovery, once-only cash movement and report authorization. Local diff check only; hosted gates required. Recurring expenses, chart/history and quotation/policy parity remain.
- Ordinary expense/report candidate e60646c111f6cd212268f663b1e58f04ad147d6b published after production gates passed; software 46754244391 and Android 46754244361 pending.
- Ordinary quotation candidate: shared scoped service adapters, native quote form/review/save/customer selection/history/cancel, cash or credit conversion with authoritative recheck. Installed assertions cover save/replay, stock/cash invariance, cancellation and cash conversion exactly once. Local diff checks only.
- Next: verify expense parent before publishing quotation candidate; quotation production policy and pre-sale job parity, recurring expenses, report chart/history and cross-platform integration remain.
- Known external gates: physical Windows DPI, Android/tablet, printer, fiscal review; no production data or promotion. Hourly sole scheduler retained; no verified event wake-up or production write fence. Issue #14 records exact CI and next action; prior incident evidence remains in Git history and issue #14.

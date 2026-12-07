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
- Expense/report exact gates passed; quotation a3c00fd integrated; exact quotation gates pending. Owner chart and transaction history candidate extends existing report journal with paginated read-only detail, owner authorization and reconciliation assertions. Quotation exact software 46759737465 and Android 46759737650 passed; reporting candidate 7f64837 published; exact gates pending. Ordinary recurring expenses candidate adds owner operator schedule revision/archive, due review/stage/apply/cancel, exact recovery/history, duplicate cash prevention and authorization assertions. Pre-sale job/policy, refunds and cross-platform integration remain.
- Ordinary recurring expense exact software 46780784060 and Android 46780784145 passed. Cash refund/void candidate exposes existing owner-only cash compensation journal to ordinary operator, reviewed stage/apply/cancel, exact recovery and history; regression asserts cash replay, owner denial, invalid void after refund, no stock restoration. Credit reversal remains separate.
- Verified latest supplier/order/backup/browser integration 08c6560: software 46855821765 and installed Android 46855821682 passed. Next candidate introduces authenticated minimal desktop customer directory on Android pairing screen, read-only, session-fenced and no local merge. Shared customer writes, financial synchronization and hosted server remain open. Housekeeping stale plan parked.
- Known external gates: physical Windows DPI, Android/tablet, printer, fiscal review; no production data or promotion. Hourly sole scheduler retained; no verified event wake-up or production write fence. Issue #14 records exact CI and next action; prior incident evidence remains in Git history and issue #14.

## Customer sync integration and branch recovery

Integrated commit and recovery SHAs for seven merged feature branches removed by verified housekeeping run 46974548207. Windows and Linux push run 46915060333 and Android push run 46915060646 passed on develop at `9ac371e3d3bb9a065f94576f4dfb489032efddab`.

- `feature/native-android-ordinary-auth` at `a4094d6a592fb9e310329a4ad9b65fd67ae13e14`
- `feature/native-android-ordinary-cashier` at `2cec076a51947378683a59993692cfa6053943ad`
- `feature/native-android-sync` at `1678d866d4989d8fa9593caef8a7e11f2f053d1f`
- `feature/native-database-lifecycle` at `d7fad0040f5afd2ad96440f3f52bde3577ed0a69`
- `feature/native-owner-backup` at `29c30a57d72bb36879dc178cac7a106bcea38003`
- `feature/native-sync-restore` at `8b5ada349e1fc74ae0da86b46cf14df5b99fbeed`
- `feature/customer-sync` at `9ac371e3d3bb9a065f94576f4dfb489032efddab`

The Windows package lifecycle gate now exercises a synchronized customer and credit sale across a crash and backup restore, checking one receivable and one stock deduction on replay. Native operator sale submission remains open.

The paired Android cashier candidate introduces desktop checkout for one fixed-price service SKU and quantity. The desktop shift supplies the cashier, pricing and inventory ledger. Android displays paid, change and outstanding balance, saves the exact confirmed request and retries it after an interrupted reply. The installed HTTPS scenario charges PHP 20 with PHP 7.50 received and reconciles the sale, paper stock, drawer and customer balance after reconnect.

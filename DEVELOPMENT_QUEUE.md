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
- Known external gates: physical Windows DPI, Android/tablet, printer, fiscal review; no production data or promotion. Hourly sole scheduler retained; no verified event wake-up or production write fence. Issue #14 records exact CI and next action; prior incident evidence remains in Git history and issue #14.

## Owner-approved CI housekeeping recovery plan — 2026-12-02

Verified develop `1a4df54af341769ebd726de434e2a6c9693490d4`: software 46780784060, Android 46780784145 passed. Independent maintenance/branch-housekeeping lane; no develop mutation or new scheduler. All targets must pass fresh protection, exact-tip CI, integrated head, ancestry, open PR and active-run checks in read-only preview and again before exact-lease deletion. Record recovery in issue #14 before deletion, verify absence afterwards. A changed develop or target aborts; never bypass protection. Retain protected and divergent refs. Future cleanup uses a freshly pinned approved plan on this same lane after accepted integration, not unrestricted branch scanning. Refund candidate remains separate.

- `feature/native-android-ordinary-auth` recovery `a4094d6a592fb9e310329a4ad9b65fd67ae13e14`; gates software 46543172043, android 46543172332; integrated `1a4df54af341769ebd726de434e2a6c9693490d4`.
- `feature/native-android-ordinary-cashier` recovery `2cec076a51947378683a59993692cfa6053943ad`; gates software 46605091146, android 46605091164; integrated `1a4df54af341769ebd726de434e2a6c9693490d4`.
- `feature/native-android-sync` recovery `1678d866d4989d8fa9593caef8a7e11f2f053d1f`; gates software 46260203952, android 46260203967, bridge 46260204067; integrated `1a4df54af341769ebd726de434e2a6c9693490d4`.
- `feature/native-database-lifecycle` recovery `d7fad0040f5afd2ad96440f3f52bde3577ed0a69`; gates software 46321033854, android 46321033862; integrated `1a4df54af341769ebd726de434e2a6c9693490d4`.
- `feature/native-owner-backup` recovery `29c30a57d72bb36879dc178cac7a106bcea38003`; gates software 46323209223, android 46323209144; integrated `1a4df54af341769ebd726de434e2a6c9693490d4`.
- `feature/native-sync-restore` recovery `8b5ada349e1fc74ae0da86b46cf14df5b99fbeed`; gates software 46315938556, android 46315938567; integrated `1a4df54af341769ebd726de434e2a6c9693490d4`.

## Recovery record for merged feature branches

Integrated develop commit `9ac371e3d3bb9a065f94576f4dfb489032efddab`. Verified push runs 46915060333 and 46915060646. The following refs are eligible for removal only after the housekeeping workflow confirms their exact tips, ancestry, acceptance and absence of active dependencies.

- `feature/native-android-ordinary-auth` at `a4094d6a592fb9e310329a4ad9b65fd67ae13e14`
- `feature/native-android-ordinary-cashier` at `2cec076a51947378683a59993692cfa6053943ad`
- `feature/native-android-sync` at `1678d866d4989d8fa9593caef8a7e11f2f053d1f`
- `feature/native-database-lifecycle` at `d7fad0040f5afd2ad96440f3f52bde3577ed0a69`
- `feature/native-owner-backup` at `29c30a57d72bb36879dc178cac7a106bcea38003`
- `feature/native-sync-restore` at `8b5ada349e1fc74ae0da86b46cf14df5b99fbeed`
- `feature/customer-sync` at `9ac371e3d3bb9a065f94576f4dfb489032efddab`


## December 7 verified feature-branch housekeeping plan

Owner requested removal of redundant features only. Verified develop: `953fb6512504d6608ad83d670d1bf0283e723c93`. This maintenance-only recovery plan is recorded before any deletions; GitHub tracker #14 receives the deletion results. Preserve non-feature branches, open PR dependencies and any unverified or moved refs.

- `feature/android-paired-collections` → `93b0f3c5364149424a1f5388cc129efd2fafa2bd`
- `feature/android-paired-document-pricing` → `e11ad27457a63fcdfe03449c05716bcfc640edf5`
- `feature/android-pairing-diagnostics` → `2b720e232eaf322bf86e5d95200098919ae50f5f`
- `feature/audit-repairs` → `e08a09aeffe94503e27e37449bed759190176a8c`
- `feature/catalog-bulk-pricing` → `93cb1a733165e45cca1c6fd190933dbad72edb69`
- `feature/catalog-service-copy` → `418be87005919c6beb695ec7065135c68c9dbd5b`
- `feature/date-scoped-sales-overview` → `49d7870efbd9ec1cfcf963bbca1baaf0e70778bf`
- `feature/document-print-pricing` → `a1eecaad01780c9e925d59ddc16bd1eb4a24da7f`
- `feature/document-sale-restart` → `9ff9bf4ef99ae72f6ba98197f27c07c5253944e2`
- `feature/early-inventory-reorder-warnings` → `f9b05e189e67929d5fcb1f1932bd706b8337181a`
- `feature/equipment-checklist` → `a2d5b383720eb103901e2a05d6e6f92b3b657e03`
- `feature/financial-dashboard-revenue-trend` → `c910cc6d7e2d6ade759e7554783027d7aa3be44d`
- `feature/group-identical-cart-services` → `594f7b430b0102f35dd59932f139d3f30cdb8780`
- `feature/inventory-demand` → `6e839b6cf3d5b36d400fd0745d67100613908597`
- `feature/milestone-4-native-android-checkout` → `787fe6889e1c0b3b089b327202020f643e5ab1eb`
- `feature/milestone-4-native-service-pricing` → `95a8a2b066e16d913e7825179943d4e11d1f6836`
- `feature/milestone-4-touch-checkout` → `7f3b4f827278d2716749244b0d18e1e7436abbd9`
- `feature/multiple-service-consumables` → `2cf8cc7ccbec474959edf976c5b2dc3ba0c6d09f`
- `feature/paired-cashier-sale` → `4cdcb37f76a72a8ae7dbd572dba74e5c929581b4`
- `feature/paired-customer-balance` → `6c82dfbbf87cb4257f6e06db61a1bcc0a89e47c3`
- `feature/paired-sale-reconciliation` → `1154089743de3aae5c9c34f242312ec153e964b6`
- `feature/print-loyalty-card-and-lookup` → `178bd8288103fae6dda63fe312961014355fae76`
- `feature/quick-print-estimate` → `22c9f2fe5f6c8d295b8361e4c7f137dcfff0cb13`
- `feature/receipt-reversal-review` → `cd94c8dd866c470c6ee3f9ac7b1fbcd0c68b971a`
- `feature/sales-ledger-parity` → `020f4127a40df22d2bdf310ccc756ece2ec4635d`
- `feature/service-custom-options` → `ae6fb820e798d6455b54c2eb6fce1acadebe8141`
- `feature/service-template-starters` → `fe0c8d2e6436f0a1fb6c7d5740a4806e74b1b2f5`
- `feature/supplier-csv-import` → `d4629e969631db444ad0644ef28b77aafc536fa1`
- `feature/weighted-inventory-reorder` → `fa0138cfb4be11ed783a8669a9561079ec607026`
- `feature/windows-android-pairing` → `423c9f289dd2dd924d9113a8d680043d78dccd8e`
- `feature/windows-clean-header` → `501bb3474f5ec344d55c78e859bc02124c008ae6`
- `feature/windows-desktop-window` → `8f07c5d3c284a4efe0f8771a9d03082ddf20bd8d`
- `feature/windows-pairing-preflight` → `1c16a7f2270e9b1b927e15691215d7c548388cad`

## Dec 7: approved provisionally eligible branch recovery refs

Integrated develop `93863500a438f9ac64083effa906eabbab21b755`; exact software 47814970601 and Android 47814970794. Only the following branches are authorized for this apply plan after the verified housekeeping workflow revalidates them. A successful apply posts deletion evidence separately to issue #14; this entry alone does not claim deletion.

- `feature/milestone-4-unified-ui-batch` at `d9326c0f720845e6568f5d42f0b68bab8875dd96` (software 47763254253; Android 47763254443).
- `feature/milestone-5-consolidated-acceptance` at `26e1e42b8d8de38db29cc00ddbedd39eb7370f9e` (software 47782760026; Android 47782760024).
- `fix/pilot-audit-job-financial-integrity` at `3db7ea05ea23eeaec083dc46f8d7b434c4e12e56` (software 47805354727; Android 47805354738).
- `security/portable-startup-integrity` at `58b707a7a51819a846096cc4f4ecc41d3ce7182d` (software 47809719096; Android 47809719015).

## Dec 7: PR #66 branch recovery ref

Verified integration `4a4610a6c157e8db7b4cc822cb3a720dc14b9754` (software 47826540396, Android 47826540436). Authorized exact branch `feature/windows-preview-backup-restore` at `a1401bc6683bdeaf2e4080430958e541397c0b0a` (software 47821344300, Android 47821344321). The housekeeping workflow must revalidate all checks and post the actual result to issue #14 before this can be reported as deleted.

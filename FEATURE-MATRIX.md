# Printshop POS M2 — operational product roadmap

Owner-approved 2026-12-01. This is the current completion matrix; historical acceptance notes below are not the definition of product completion. Scope includes native Android, Windows and web/PWA. Evidence is recorded in issue #14 and Git history. A milestone is integrated only when the ordinary authenticated workflow (not training alone), applicable regression and required exact integration gates pass; physical and fiscal acceptance are separate.

| Milestone | Current state | Exit criteria |
| --- | --- | --- |
| 1. Functional native POS | In progress | Ordinary owner/cashier accounts, catalog, inventory, cash/credit checkout, collections, quotations, receipts/reprint, jobs, expenses, reports and recovery are usable with synthetic ordinary database on installed Android; authenticated boundaries, transaction replay, ledger and stock correctness verified. |
| 2. Cross-platform integration | Partial | Authenticated inventory sync established; sales, customers, financial and other agreed shared data reconcile reliably across Windows/Android/web; offline, conflict, restart and backup recovery tested; no duplicate financial effect. |
| 3. Original feature parity | Pending refreshed audit | Compare original Printshop-POS and owner requirements; implement or explicitly disposition every missing feature including service configuration, demand tracking, equipment/supply, expenses and reports. |
| 4. Professional unified UI/UX | Pending | Touch-first minimal native screens, accessibility, adaptive sizing and supported kiosk behavior; no unsupported always-on-top claims; verify target viewports and real-device limitations. |
| 5. Consolidated acceptance | Pending | Exact integrated source and packaged Windows/APK/web acceptance, install/upgrade/restart/restore, security, privacy, financial concurrency, LDC evidence and regression matrix. |
| 6. Release and shop acceptance | Pending external evidence | Versioned checksummed candidate, rollback and operator guide, physical Windows DPI/device/tablet/printer tests, fiscal review and separate authorized promotion. |

Current ordinary native engineering: owner management and encrypted restore (9fa707b), cash/credit/collections (PR #23), receipts (1aa7fd3), production jobs (99d8812), and expenses/report summaries (e60646c) integrated. The expense/report exact software 46754244391 and Android 46754244361 gates passed. Quotations (a3c00fd) integrated, exact gates pending. Training-only workflows do not count as ordinary functionality. Milestone 1 remains open for remaining parity, integrated tests and recovery; see DEVELOPMENT_QUEUE.md. No invented overall percentage.

## Historical engineering evidence


Engineering checkpoint: commit 22918376a973538ab0bc8815a5103e4c24954d68, CI runs 45732402008 and 45732394799. The final release commit must pass independently.

| Capability | Scope / evidence |
| --- | --- |
| POS and pricing | Catalog/quantity/discount/tax, held orders, quotations, cash and manual electronic payment bookkeeping; automated |
| Receipts | HTML export, print preview and historical branding; browser automated; physical printer deferred |
| Production | Sale-linked print jobs and payment-gated completion; automated |
| Customers | Receivables, cash collection and recovery; automated |
| Cashier | Shift, drawer movements and replay-safe recovery; automated |
| Inventory | Availability, thresholds, alert acknowledgment, supplier drafts, cost/history, archive/restore; automated |
| Reports | Complete Manila-date finance range; automated; not audited accounting statements |
| Offline | Sale and stock queue, owner isolation, conflict/replay recovery; automated; browser-local records must be preserved |
| Access | Authentication, targeted authorization, role-protected discounts and mutation ownership; automated; full external security assessment not performed |
| Backup | Verified SQLite snapshot, current and legacy restore and actual baseline upgrade; automated |
| LDC | Startup/comprehensive software checks and privacy-minimized support ZIP; regression-tested |
| Windows | Bundled x64 runtime and isolated install/start/stop/restart/uninstall smoke; automated CI, not physical shop installation |
| Browser/PWA | Responsive Chromium workflows; Linux HTTPS gate; actual tablets and native display scaling deferred |
| Payment processing | Manual recording only; no real gateway, card or wallet settlement |
| Compliance | Non-tax pilot receipts; BIR review deferred |

Known limitations: legacy replay without a fingerprint requires reconciliation; unconfirmed local records are not centrally locked across terminals; no automatic destructive discard; server backup excludes browser IndexedDB and session.secret; offline price conflicts require operator reconciliation; physical stock is not automatically returned on refunds; no native Android APK or macOS package. Do not use for real sales until shop acceptance and compliance are completed.

## v0.9.7 extended acceptance
Virtual PDF output for all five receipt formats passed CI 45734634658 and 45734628690. Browser DPR and Android touch/offline tests have been submitted, not yet verified. Emulation cannot certify native Windows DPI or physical tablet installation.

CI 45737463509 and 45737457229 passed measured 100/125/150% Chromium DPR simulation, Android touch checkout and offline reconciliation, tablet portrait/landscape and PWA readiness checks. A hosted Windows bundled baseline/candidate lifecycle gate is submitted for verification. The baseline is rebuilt from pinned v0.9.5 source and lockfile; it is not a byte-identical historical installer. Actual OS DPI, real devices and physical printer remain unverified.

Durable expense recovery passed CI 45744443359 and 45744436626. A bounded concurrent single-server financial replay and contested-stock/receivable gate is submitted, not yet verified. This is a correctness test, not a production capacity estimate.


## Native Android inventory synchronization — November 29, 2026

Integrated develop `db195fe65cb009ac3049704b8f2811376c10509c`: Windows/Linux 46263628915 and native Android 46263628905 all passed. Native debug APK is an engineering candidate, not production signing or physical device acceptance; the earlier 0.9.6 matrix above is historical.

| Capability | Current engineering status |
| --- | --- |
| Native local POS | Catalog/pricing, quotations, audited cash and credit checkout, production and receipt history previously integrated |
| Android inventory sync | Explicit authenticated HTTPS pairing, authoritative inventory read, reviewed stock outbox, exact retry/ack, conflict review and closure; installed emulator against disposable desktop passed |
| Native backup | Encrypted archive and additive migration through schema 25, including sync history validation; restore with any sync history remains intentionally blocked |
| General shared business data | Sales/financial/customer replication and broader parity not established by the inventory gate |
| Release and physical | Touch-first accessibility, kiosk, physical Windows/device/printer acceptance and BIR review remain open |

## Milestone 3 draft: loyalty and supplier-alert boundaries

- Windows/web loyalty checkout lets a registered customer redeem whole points for a pre-tax PHP discount on a new, fully paid sale. It does not apply to credit, held/quote conversion, or native Android. New redemptions require a connection; an interrupted submission can only be confirmed against the server's actual price and points balance. The saved receipt records both redeemed and earned points. Refunds restore redeemed points, remove earned points and leave materials unchanged; if earned points were already spent, the deficit must be earned back before redemption.
- The original POS had both in-app notification records and a schedule-driven critical-stock worker with optional SMTP. M2's existing shortage and early-reorder warnings cover the in-app threshold case. Off-hours rules, server-side event history, and external delivery are not established by those warnings. No SMTP, external deliveries, or support for monitoring while the POS server is stopped are enabled by this draft.
- Draft evidence belongs to PR #56. Local API/browser or hosted emulator evidence does not certify physical Windows–Android sync, the receipt printer, or production use.

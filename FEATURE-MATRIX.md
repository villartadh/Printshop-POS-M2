# Printshop POS M2 — operational product roadmap

Owner-approved roadmap; order and scope updated in issue #14. This is the current completion matrix; historical acceptance notes below are not the definition of product completion. Scope includes native Android, Windows and web/PWA. Evidence is recorded in issue #14 and Git history. A milestone is integrated only when the ordinary authenticated workflow (not training alone), applicable regression and required exact integration gates pass; physical and fiscal acceptance are separate.

| Milestone | Current state | Exit criteria |
| --- | --- | --- |
| 1. Functional native POS | In progress | Ordinary owner/cashier accounts, catalog, inventory, cash/credit checkout, collections, quotations, receipts/reprint, jobs, expenses, reports and recovery are usable with synthetic ordinary database on installed Android; authenticated boundaries, transaction replay, ledger and stock correctness verified. |
| 2. Cross-platform integration | Partial; remaining physical device acceptance deferred | Authenticated inventory sync established; sales, customers, financial and other agreed shared data reconcile reliably across Windows/Android/web; offline, conflict, restart and backup recovery tested; no duplicate financial effect. |
| 3. Original feature parity | Scoped engineering complete; PR #56 integrated | Compare original Printshop-POS and owner requirements; implement or explicitly disposition every missing feature including service configuration, demand tracking, equipment/supply, expenses and reports. |
| 4. Professional unified UI/UX | In progress | Touch-first minimal native screens, accessibility, adaptive sizing and supported kiosk behavior; no unsupported always-on-top claims; verify target viewports and real-device limitations. |
| 5. Consolidated acceptance | Pending | Exact integrated source and packaged Windows/APK/web acceptance, install/upgrade/restart/restore, security, privacy, financial concurrency, LDC evidence and regression matrix. |
| 6. Sample-data test release | Pending acceptance | Versioned checksummed candidate, rollback and operator guide. Remains sample-data only; no production promotion. |
| 7. BIR compliance and shop release decision | Separate, deferred | Formal fiscal review and separate authorization before real-shop use; does not block the sample-data test release. |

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
- The original POS had foreground stock notifications and a schedule-driven critical-stock worker with optional SMTP. M2 now implements opt-in weekday off-hours and weekend monitoring on the running POS server, Manila clock, with acknowledgment and retained in-app history. This is separate from the forecast-only early-reorder warning. Managers can choose strictly below or at-or-below the critical minimum, using available stock after reservations. Zero available always triggers. Unresolved reminders may repeat after an opt-in 5–1440-minute interval; default is no repeat, and a worsening shortage can alert immediately. Optional SMTP delivery from the original is deferred, not implemented. The scan evaluates up to 100 lowest available quantities, retains up to 200 events, and excludes training data. There is no monitoring while the POS server is stopped or external delivery.
- Draft evidence belongs to PR #56. Local API/browser or hosted emulator evidence does not certify physical Windows–Android sync, the receipt printer, or production use.


### Milestone 4: unified touch layout and managed kiosk

Windows/web and PWA checkout share a pinned payment preview, tap targets of at least 44 CSS pixels for the main controls, a decimal input hint, and keyboard/screen-reader names for payment selection and split removal. Hosted Chromium touch geometry at 390 and 320 CSS pixels and offline reconciliation are the acceptance targets for this slice; they do not certify native Android checkout or actual hardware.

The standalone Android cashier reviews cash change or credit balance beside the consent and save controls, with 48 dp touch targets and an explicit pending-state notice. Installed emulator coverage must confirm both reviews and preserve existing pending, recovery and ledger behavior. Paired-device checkout is separate.

Android owner service pricing supports editing existing bulk tier quantities and rates as a draft, matching the Windows edit workflow. The authenticated pricing save and duplicate-threshold checks remain authoritative; the advanced option-group editor and full pricing parity remain separate.

The native launcher, owner dashboard and reviewed cashier payments share adaptive panes: narrow screens and large text stack controls; wider tablet windows show related areas side by side. Operator actions and payment review controls have 48 dp touch targets, with explicit field label associations, section headings and status announcements. The owner can start and end managed Android lock task only where device policy allows it; the app does not enroll devices, change policy, silently use screen pinning or act as an overlay. A physical managed-device exercise and hardware acceptance remain separate from installed emulator geometry and unmanaged guard evidence.

The Android owner catalog supplies editable document, signage, photo/ID, and finishing templates without pre-filled prices or stock links. Creating from a template saves the service and applicable billing profile together. This batch does not implement Windows-only advanced options, separate paper-size/colour rates in the native editor, supplier purchasing, or full Android report parity.

### Original POS comparison for the Milestone 3 closeout

Reference: original Printshop-POS snapshot `55c101dcb13268737945a768653c6e8520f1e65c`. Original code and operator flows are the comparison, not a claim that the original snapshot's CI passed. PR #56 is the single closeout candidate; its final exact-head results and any unresolved disposition belong in issue #14.

| Area | Windows / web implementation and verification | Android and release boundary |
| --- | --- | --- |
| Services and cashier | Multiple inventory-linked materials, size/color prices, templates, service copy, bulk tiers, custom options, margin estimates and standalone print calculator. The calculator does not take payment or deduct materials. Quote, cart and receipt pricing are regression-tested. | Paired checkout covers document size/color and retry. The advanced service editor and standalone calculator are not native Android parity. |
| Inventory, suppliers and equipment | Demand history and weighted reorder suggestions, shortage and early warnings, QR labels and exact barcode receiving, supplier CSV preview/apply, order history/document printing, catalog and completed delivery comparisons, protected supplier documents, and a separate equipment/supplies readiness checklist. #56 adds off-hours in-app alerts. | Native stock and paired inventory paths regress in emulator. Supplier administration, off-hours alert settings/history, equipment checklist, forecasts and physical barcode handling are not certified on Android. |
| Customers and receipt handling | Customer balances and cash collections, points earned, printable loyalty card and QR customer lookup, browser receipt zoom and explicit reversal review. #56 adds connected checkout redemption and point restoration on refund. Reprints use saved receipt data. | Native receipt history/reprint and collection paths have emulator checks; the new redemption form and reversal review are Windows/web only. QR lookup identifies customers and does not authorize a payment. Physical receipt printing remains separate. |
| Daily work, expenses and reporting | Held orders, production jobs, quotation conversion, expense records, date-scoped Sales Ledger and historical receipts, Sales Overview, revenue trend, P&L and CSV. Tests compare billed sales, payments and outstanding balances across Manila date boundaries. | Native jobs, expenses and report summaries have regressions; the expanded Windows/web financial report views are not native Android parity and do not certify fiscal reporting. |

The parity evidence above is functional Windows/web and scoped native regression evidence, not device acceptance, equivalent Android admin screens, live email delivery, or real-shop approval.

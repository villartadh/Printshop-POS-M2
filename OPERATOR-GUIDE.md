# Printshop POS 0.9.6 software pilot operator guide

Use this candidate with synthetic transactions until the installation, hardware and compliance checks have been completed at the shop.

## Windows x64

1. Verify the ZIP against the supplied SHA-256 file and extract it into a new folder. Keep the extracted package for uninstalling this version.
2. Run `INSTALL.cmd`. The installer prints the versioned release path under `%LOCALAPPDATA%\Printshop POS\releases`.
3. Open `RUN-POS.cmd` in that release and keep its terminal open. The launcher opens Edge or Chrome when available. You can also open `http://127.0.0.1:3000/`. Create the first administrator with a unique password.
4. Add the shop's own catalog and prices, stock and payment settings. Open a cashier shift before taking payments. Select a registered customer before accepting a partial payment. For GCash and other methods that require confirmation, record the tender only after you verify that the funds arrived. If they haven't arrived, leave the amount unpaid on the registered customer's account rather than entering an unconfirmed tender. A new cart uses the selected customer's group discount; switching customers clears the previous cart's discount override.
5. Stop with `STOP-POS.cmd` or Ctrl+C in the launcher. Update by installing a newer version alongside the previous release. Review and back up the shared data before switching versions. A downgrade may require restoring a compatible copy.
6. Run `UNINSTALL.cmd` from the extracted package after stopping POS. This removes that version's program files. The shared `%LOCALAPPDATA%\Printshop POS\data` directory, including backups, is retained.

After an abrupt shutdown, reopen `RUN-POS.cmd`. Startup verifies a snapshot of the existing database before opening it. If support is needed, run `SUPPORT.cmd`. It creates a reviewable ZIP in `%LOCALAPPDATA%\Printshop POS\support` containing a status summary.

## Backup and recovery

The launcher creates a verified SQLite snapshot before starting against an existing database. Run `BACKUP.cmd` from the installed release to create an additional verified copy. Keep restricted copies of verified backups and `session.secret` under the shop's backup policy. To verify a database file, run `runtime\node.exe scripts\database-maintenance.mjs verify "PATH-TO-BACKUP"` from the release directory. Drag a backup file onto the installed `RECOVERY-COPY.cmd` to create a verified recovery copy under the data directory. That action preserves the live database. Stop POS and preserve the complete current data directory, including any SQLite WAL/SHM files, before replacing anything. Never mix files from different SQLite snapshots.

The administrator's Business Data JSON export is for review only, not a restorable backup. It contains sensitive financial and customer data and must be protected. The complete SQLite backup contains account hashes, business records and replay protection; retain it securely. Browser-local unconfirmed payments, drawer adjustments and offline sales are not part of server backups. Confirm them on every terminal before restoring; do not clear browser storage. New version-marked databases require all current recovery tables, essential columns and inventory alert triggers. Unversioned older backups may be checked and migrated; verification alone does not prove an old backup has all data.

### Restore a verified backup

Finish synchronizing offline transactions on all terminals and sign them out. Stop POS, drag the selected backup onto `RESTORE-POS.cmd`, and type `RESTORE` when prompted. Restoring brings back the records as of the backup date. The tool verifies the replacement and saves a verified copy of the current database in the recovery folder before switching. Reopen POS and review the records. If the current database fails verification or its journal is still active, the restore stops. Preserve the full data directory for support in that case.

## Receipt and device acceptance

- Open Devices and record the browser and printer readiness results. In Windows, print the printer's driver test page on the intended printer.
- Use a synthetic sale in POS. Preview a receipt at the shop's paper width and use Print / Save as PDF. Select the physical printer and confirm readability, margins, totals, paper feed and any cutter or drawer behavior the shop uses. Reopen Receipt and print again. A print dialog or PDF is evidence of browser output only.
- Keep slips marked non-tax pending BIR review. Record electronic refunds in POS only after confirming the refund with the original provider.
- Use real device and PWA acceptance before serving tablet transactions. The browser PWA has no native Android package in this release.

## Optional HTTPS for shop tablets

The default local HTTP listener stays on loopback. Set the following four environment variables in the shell that launches `RUN-POS.cmd`, then restart the server.

| Variable | Value |
| --- | --- |
| `POS_HTTPS_ORIGIN` | Canonical HTTPS origin such as `https://pos.shop.example:3443` |
| `POS_HTTPS_BIND` | Specific IP address on the POS host's shop network |
| `POS_HTTPS_CERT` | Local path to the PEM certificate chain trusted by all intended tablets |
| `POS_HTTPS_KEY` | Local path to the matching private PEM key |

Set up the first administrator on the local console and use password sign-in on tablets. Match the URL and certificate to the shop's DNS configuration. Limit network access to the authorized shop network and verify certificate trust without bypassing browser warnings. Check login, checkout, offline reconnect, receipt preview and PWA installation on each intended device. Keep the key outside the release and restrict access.

## Development companion (source workspace only)
Run START-LDC.cmd with Node 22.12+ in the 22 series. Option 1 uses the startup gate (locked dependencies, regression, TypeScript, build and isolated API). Option 10 runs the comprehensive software gate after the same checks; it requires installed Chromium, OpenSSL, and a separately checked-out pinned v0.9.5 source at .baseline-v095 with its locked dependencies installed. CI provisions these prerequisites. Stop the managed server before rebuilding. The comprehensive gate stops on first failure and records remaining steps as blocked. Gate evidence is stored under .ldc; the support ZIP includes only generated allowlisted status, current-session gate summary and SHA-256 checksums. Raw logs, databases, settings, credentials and customer records are excluded. Physical device acceptance is separate.

## Troubleshooting and recovery
| Symptom | Operator action |
| --- | --- |
| Server will not start | Do not delete the database. Check the launcher message, stop any other POS instance normally, and run SUPPORT.cmd. |
| Offline checkout or sync conflict | Open Offline Record Recovery. Confirm the original record only after resolving the conflict with the manager; never recreate a paid order. |
| Unconfirmed customer payment | Open Customers; retry the original payment reference. Do not collect cash a second time. |
| Unconfirmed drawer adjustment | Open Cashier Shifts; retry the original reference. Do not move the cash again. |
| Changed price on a queued sale | Preserve the original record. Manager must reconcile the original order and actual amount received; no silent repricing or discard. |
| Invalid backup or schema | Preserve the entire current data directory; do not delete or recreate missing tables. Use a verified backup or escalate. |
| Printer not listed or receipt cut off | Confirm Windows driver test page and paper width, then repeat the synthetic print test. |
| Device not trusted | Check configured HTTPS origin and certificate trust. Never bypass browser security warnings. |
| Shift discrepancies | Count actual cash and record the reconciliation note; never overwrite historical sales to force agreement. |

## Regulatory boundary
Every generated document is a non-tax pilot document, regardless of selected document type or branding. Do not substitute it for a duly authorized invoice or use this system for live sales before applicable registration and acceptance. Consult the registered RDO/accountant regarding POS accreditation, PTU, electronic invoice authority and applicable reporting. See BIR-GAP-ANALYSIS.md in the source package. No official registration or approval is asserted.

### Non-fiscal ledger review (developer workspace)
From a locked source workspace with Node 22, run `node scripts/ledger-review.mjs VERIFIED_BACKUP.db NEW_REPORT.json` on an isolated current-schema SQLite backup, not the live database. Exit 0 means the selected arithmetic/link checks passed; exit 2 requires manager/accountant review; exit 1 indicates a failed review. The report is non-fiscal and references internal record IDs, so keep it private. The tool never repairs data or overwrites an existing report. No BIR journal or certification is implied.

### Business review export privacy (schema 1.2.0)
The administrator-only JSON export retains business configuration, customers, sales, stock, shifts, expenses, reversals, collections and audit records. It excludes authentication data, internal mutation request/response records, replay identities and per-user notification acknowledgment state. Those remain in the complete SQLite backup. JSON is not a restorable backup or anonymized dataset; protect it as confidential financial and personal data. The HTTP response is marked no-store. Older JSON consumers must account for the schema change.

### Expense correction
Record positive numeric amounts to centavo precision. Administrators and managers void mistakes with a reason rather than deleting the original record. Active financial reports omit voided expenses; the original amount, identity, date, void actor/time/reason and audit event remain in the database and private review export. This is a pilot correction, not an authorized fiscal adjustment. Legacy expenses deleted before this change cannot be reconstructed. If an expense submission is unconfirmed, review existing records before repeating it; create replay protection is not yet implemented.

### Expense recovery
Expense recording now reserves the original amount, category, description, vendor, date and request reference in this browser's recovery storage before sending. Retry only the original reference; even a subsequently voided expense is acknowledged without reactivation. Pending records block new expense entry for that operator in this browser. Do not clear browser data or pay/record the same expense again. For an unapplied expense, balance collection or drawer adjustment, open **Reconcile Unapplied Request**. Only use this after reviewing the original request with a manager and confirming that no money changed hands; enter the reason and confirm. The server refuses if the reference was already recorded. A successful cancellation records a permanent reference fence and audit entry before the original browser reservation is cleared. If the acknowledgment is lost, repeat the reconciliation of the same reference, not the payment. An operator attestation is not independent proof that physical funds did not move. If funds moved or the outcome remains uncertain, do not cancel; use the original retry or escalate. The server requires a reference; old clients must be upgraded.

Database schema 3 includes supplier order history in complete SQLite backups. Earlier schema 2 backups can be restored and upgraded. Supplier orders already present in a schema 2 backup carry forward. Orders recorded after the backup date require reconciliation against supplier references before operations resume.

Database schema 2 introduces the monetary cancellation ledger. It is included in complete SQLite backups and omitted from non-restorable business JSON. Version 0 and 1 backups can migrate when complete for their version. Restoring an older snapshot also rolls back its cancellation/replay ledger; stop and reconcile every terminal and any activity after the backup date before resuming. Never switch an older executable against a newer schema.

## Guided native Windows acceptance (source workspace)
On a disposable English Windows 11 x64 desktop with one monitor, prepare the locked source dependencies and install Chromium with `npx playwright install chromium`. Extract verified v0.9.5 or v0.9.6 and v0.9.7 Windows distribution ZIPs separately. Double-click `scripts/windows/START-NATIVE-ACCEPTANCE.cmd`; confirm the disposable desktop, enter both extracted folders, and allow the actual display-scale and synthetic lifecycle checks. The launcher checks release manifests and the unused loopback port; the harness stores a unique native evidence folder under `.ldc`. A failed gate is not acceptance. Confirm the original Windows scale was restored after the run. Do not run on a live shop machine. Printer, tablet and regulatory acceptance are separate. This is a source-workspace launcher, not part of the ordinary operator distribution.

## Guided physical printer and actual-device evidence (source workspace)
Use a separate disposable test installation with synthetic transactions and credentials only. Stop the LDC-managed POS before opening the recorder. In START-LDC.cmd select 11 for the physical printer or 12 for actual-device PWA acceptance. Alternatively run `node scripts/physical-acceptance.mjs printer` or `node scripts/physical-acceptance.mjs device` from the source workspace. Confirm SYNTHETIC ONLY and record PASS, FAIL or BLOCKED for each observed check. Use BLOCKED when hardware or a prerequisite is unavailable; do not mark unobserved checks PASS. Repeat separately for each intended device and printer configuration. Reports are uniquely named `physical-*.json` under `.ldc`, contain only fixed checklist IDs, statuses, version and timestamp, and are operator attestations, not automatic hardware verification. Keep evidence privately with the corresponding release identity and device/configuration record; no credentials or customer records. The recorder does not launch a test server, change printer settings, or execute physical tests. Native Windows DPI, native Android APK and BIR acceptance remain separate.

### Portable Windows preview: owner backup and restore

Close the POS preview (and finish any open shift), then double-click
**POS Backup and Restore.cmd** beside **Printshop POS.exe**. Choose **Create backup**
and save a new `.db` file to a restricted local folder. This verified SQLite
copy contains private records and is not encrypted; don't share it or keep
your only copy on the same drive.

To restore, close POS, choose **Restore backup**, select the verified `.db`,
and read the replacement warning before confirming. This changes only the
Windows desktop preview database. If there is a current database, the app
saves a verified pre-restore copy to
`%LOCALAPPDATA%\Printshop POS Desktop Preview\data\recovery` first. Reopen POS
and verify records before taking new sales. Do not restore while paired
devices are active or have unsent records. This is separate from Android's
encrypted backup and the installed distribution's `BACKUP.cmd`.

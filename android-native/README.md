# Native Android — engineering preview only

The standalone native Android app uses Java, Android widgets and an app-private SQLite database (schema 25), not a WebView or browser. The engineering APK includes catalog/pricing, quotations, audited local cash/credit checkout, production, receipt history and virtual print output, encrypted backup/migration, and authenticated desktop inventory synchronization. It is not a production or fiscal release.

## Build and acceptance

Build with JDK 17, Gradle 8.9, Android SDK platform 35 and build tools 34.0.0: `gradle -p android-native --no-daemon :app:assembleDebug :app:lintDebug`. Hosted CI builds and lints the debug and instrumentation APKs, tests Java and SQLite contracts and installs both APKs on a disposable emulator. Debug signing is for engineering UAT only.

Integrated source `db195fe65cb009ac3049704b8f2811376c10509c`: Windows/Linux CI [46263628915](https://github.com/villartadh/Printshop-POS-M2/actions/runs/46263628915) and native Android CI [46263628905](https://github.com/villartadh/Printshop-POS-M2/actions/runs/46263628905) passed. PR #19 additionally passed all four hosted jobs at `1678d866d4989d8fa9593caef8a7e11f2f053d1f`.

## Synchronization scope and operator safety

- Explicit foreground HTTPS pairing with canonical desktop address, authenticated session, platform TLS verification and no stored password; disconnect or pause fences the session.
- Load authoritative desktop inventory, select the exact item and review a signed stock adjustment. Saving only stages the request locally; separately review and explicitly send waiting changes.
- Durable request identity and atomic acknowledgement retain uncertain requests for exact retry and prevent duplicate stock changes. Rejected requests remain immutable; review on desktop, record a review note, and explicitly close with a separate reason. Closure neither changes desktop stock nor resends the rejected request. Reload current desktop inventory before making a new adjustment.
- Installed acceptance uses only synthetic data against a disposable real HTTPS server: lost reply, exact retry, operator cancellation, local save, explicit send, competing change, conflict review/closure and fresh replacement. It does not establish physical device, certificate provisioning at a real shop, general sales replication or production acceptance.
- Encrypted backup and isolated historical migration preserve outbox/review/closure history. Restore currently refuses any synchronization history in either current or candidate database; do not bypass this guard or clear the outbox to restore. History-aware reconciliation is a separate outstanding feature.

## Remaining acceptance

History-aware restoration, broader business-data synchronization/parity, touch-first layout including orientation/IME/accessibility, managed-device kiosk controls, release signing/packaging and physical device/printer/fiscal acceptance remain open. Scroll fallback is intentional for small/accessibility-scaled displays. Do not attach real shop databases or record real payments in this engineering preview.

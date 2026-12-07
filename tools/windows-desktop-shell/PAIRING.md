# Windows preview: opt-in Android pairing

The desktop window stays on `http://127.0.0.1:3000`. The normal EXE starts with no network listener for pairing, even if HTTPS variables are present. Pairing is an explicit per-launch opt-in. This is a sample-data preview; it is not approved for production use.

Supply all of these in the same PowerShell session before launching the EXE:

- `POS_DESKTOP_PAIRING=1`
- `POS_HTTPS_ORIGIN`: the canonical HTTPS origin the phone will use, with the port if it is not 443
- `POS_HTTPS_BIND`: a specific interface address, never a wildcard
- `POS_HTTPS_CERT` and `POS_HTTPS_KEY`: absolute paths to the PEM certificate and corresponding private key

If pairing setup fails, the preview checks for a readable local certificate/key, certificate dates, the HTTPS hostname or IP, and a matching key. An otherwise valid certificate must still be trusted by the phone. No checks run when pairing is off.

For a real pilot, the phone must already trust the certificate and the host in the origin must match it. The app does not modify firewall rules, install a trust root, or turn off certificate validation. Keep the private key on Windows; do not transfer it to the phone or commit it. Run only on an authorized test network and keep test data separate. To return to local-only, exit the desktop app, unset `POS_DESKTOP_PAIRING`, and restart.

Hosted pairing smoke uses a disposable loopback origin and a one-hour synthetic certificate trusted only by its test client. It proves the packaged launcher actually serves the HTTPS endpoint while keeping the local window endpoint; it does not prove phone-to-PC pairing, full sync, or payment reconciliation.

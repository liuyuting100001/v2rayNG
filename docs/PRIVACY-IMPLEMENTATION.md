# Local privacy fork — implementation and acceptance gates

This is a development branch, not a certified privacy release. It preserves the upstream F-Droid package identity. Do not replace the installed app until local compilation, signing compatibility and device acceptance are checked.

## Implemented source paths
- Root mangle, DNS interception and DNS-out routing precedence; optional proxied authenticated DoH; IPv4/IPv6 output guards; dedicated IMS/EIMS interface detection and DHCP exceptions.
- Optional physical-egress protection retained across guarded startup failures and Root restarts. Explicit stop releases the owned chains. The recovery script is manual-only.
- Independent per-package deny policy, with UID resolution and protected/shared UID restrictions. System app blocking requires review. Carrier interface classification is a snapshot; reconnect after changes.
- Optional HaGeZi Samsung domain blocking and user allowlist. Offline APK code namespace and Android permission inspection using the Exodus database and Google dexlib2. No APK execution, upload or remote audit request.
- Local socket and firewall counter viewer; no TLS interception. It is a sampled snapshot, not a complete historical attribution system.
- Official Material 3 Expressive theme API, optional OLED surfaces, tablet-width profile layout.
- Windows launcher, pinned dependency snapshots per build, unit-test gate, local persistent signing key, signature-checked ADB update. No cloud build requested.

## Acceptance gates — not yet run on the target
1. Compile all Kotlin and resource code; pass the existing and newly added JVM unit tests.
2. Verify both address families on Wi-Fi and cellular with a controlled DNS and HTTP endpoint. Check strict mode on loss of core, route, network handover and root permission. Ensure no unwanted physical egress, including DNS.
3. Verify IMS registration, ordinary calls, SMS, Quick Share, local discovery, DHCP renewal, tethering, and Android network transitions. Never place an emergency call solely as a test.
4. Verify Google account, Gmail sync, FCM push, Google Prompt, YouTube, ArchiveTune and normal domestic apps under both proxy and bypass policies. Check IPv6-disabled behavior and stock kernels without IPv6 NAT.
5. Verify app firewall for unique UID apps; check shared UID rejection and system package review; verify domain allowlist and offline SDK scan.
6. Verify visual layout, accessibility and theme on phone/tablet. Verify update/install certificate and that app data survives a same-signer update.
7. Verify explicit stop, retained-guard recovery, clean rule removal and no interference with unrelated chains.

## Known scope limits
A trusted Root/kernel is assumed. This does not defeat privileged malicious kernel modules, hide the existence of an encrypted connection, guarantee that every telemetry domain is recognized, prevent app-to-app IPC, or enforce a persistent boot lockdown after reboot. Direct routes are intentionally visible to the carrier; app-specific encrypted DNS outside the proxy and unknown SDKs are not comprehensively detected. The carrier interface snapshot is not automatically refreshed for all changes. Known trackers do not establish evidence that an app actually sent information. The local build key cannot sign an update to an APK whose original signing private key is unavailable.

## Third-party data
HaGeZi DNS Blocklists: https://github.com/hagezi/dns-blocklists (GPL-3.0).
Exodus Privacy tracker database: https://reports.exodus-privacy.eu.org/ (ODbL 1.0), bundled snapshot from https://github.com/TrackerControl/tracker-control-android. Build records source revisions and hashes. No device data is used when downloading these public lists.

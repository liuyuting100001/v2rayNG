# Local privacy fork — implementation and acceptance gates

This is a development branch, not a certified privacy release. It preserves the upstream F-Droid package identity. Do not replace the installed app until local compilation, signing compatibility and device acceptance are checked.

## Implemented source paths
- Root mangle, DNS interception and DNS-out routing precedence; optional proxied authenticated DoH; IPv4/IPv6 app-scoped output guards; dedicated IMS/EIMS interface detection and DHCP exceptions. Network-stack infrastructure is excluded from the optional egress guard; this is not a device-wide system-daemon lockdown. Encrypted DNS changes the core resolver without enabling experimental kernel-level DNS rejection.
- Optional physical-egress protection retained across guarded startup failures and Root restarts. Explicit stop releases the owned chains. The recovery script is manual-only.
- Independent per-package deny policy, with UID resolution and protected/shared UID restrictions. System app blocking requires review. Carrier interface classification is a snapshot; reconnect after changes.
- Optional HaGeZi Samsung domain blocking and user allowlist. Offline APK code namespace and Android permission inspection using the Exodus database and Google dexlib2. No APK execution, upload or remote audit request. Individual runtime permissions of non-system, unique-UID apps can be granted or revoked only on explicit confirmation; signature, fixed and privileged permissions are not overridden.
- App-grouped local socket viewer with optional technical details and firewall counters; no TLS interception. It is a sampled snapshot, not a complete historical attribution system.
- Official Material 3 Expressive theme API, optional OLED surfaces, tablet-width profile layout.
- Windows launcher, pinned dependency snapshots per build, unit-test gate, local persistent signing key, signature verification and desktop-only APK output. No ADB or cloud build.

- Shared privacy panel on home screen and Settings. Persist each edit before requesting a debounced restart of the running service.

## Device feedback and next acceptance gates
The user reported working Google account management, YouTube and Quick Share with both optional guards disabled. They subsequently reported both optional encrypted DNS and physical-egress guard causing connectivity trouble. The fixes above are source changes, not verified device results. Check each switch separately after automatic service restart and then both together. Confirm the Android network's VALIDATED status and normal apps; do not count connectivity probe traffic as a proven privacy leak or suppress network validation.

## Acceptance gates — revised build not yet run on the target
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

## Follow-up after device feedback
The previous UID-wide OUTPUT rejection caused loss of connectivity in the user's test. Production startup and teardown now remove the obsolete chain; its setting is not migrated. The replacement is opt-in unreachable fallback routes within the dedicated marked routing table. It cannot prevent leaks when marking or policy rules are absent, during service stop, or if the fallback route installation fails. It is not a verified kill switch. The old rule-generator tests do not validate this new mechanism on Android.

Mobile design now uses separate settings category pages, full-screen privacy/firewall/connection views, shared Material components, moderate shape tokens and differentiated OLED surfaces. Profile editors, other secondary screens and visual device acceptance remain outstanding. References: https://github.com/android/androidify and AOSP SettingsLib. No cloud build or automatic install.

## Root compatibility follow-up
Replaced the legacy full-value mark with a single masked bit (0x01000000/0x01000000), based on the AOSP Fwmark definition and the approach in Box for Root. Capture of local TCP/UDP preserves Android's other mark bits; route lookups are verified before capture, with a marked-only terminal unreachable rule following the proxy table. Cleanup matches exact LAN rule selectors rather than deleting by priority. The route guard is scoped to active, successfully marked traffic; it does not provide boot-time or stopped-service lockdown, independent DNS coverage, or guarantees against root-level modifications. The separate experimental DNS replacement and blanket OUTPUT rejection remain retired. Actual Samsung routing and all-app connectivity require device verification. Sources: https://android.googlesource.com/platform/system/netd/+/refs/heads/main/include/Fwmark.h and https://github.com/taamarin/box_for_magisk/blob/master/box/scripts/box.iptables. No UI redesign in this follow-up.

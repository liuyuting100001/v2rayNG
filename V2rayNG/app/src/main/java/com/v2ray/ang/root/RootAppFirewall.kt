package com.v2ray.ang.root

import android.content.Context
import android.content.pm.PackageManager

/**
 * Explicit app deny rules, independent of proxy/bypass selection.
 * Uses Android package identities at setup time; never guesses which OEM services are safe to block.
 * Scope: device OUTPUT while Root mode is active, not forwarded clients or IPC on behalf of apps.
 */
internal object RootAppFirewall {
    const val PREF_BLOCKED_PACKAGES = "local_root_firewall_blocked_packages"
    private const val CHAIN = "V2NG_PRIVACY_OUT"

    fun resolveBlockedUids(context: Context, packages: String): List<Int> {
        val pm = context.packageManager
        return packages.split(',', ';', '\n', ' ').map { it.trim() }
            .filter { it.isNotEmpty() }.distinct().map { name ->
                require(name.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) {
                    "Invalid package name: $name"
                }
                val uid = try {
                    pm.getPackageUid(name, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    throw IllegalArgumentException("Package not installed: $name")
                }
                require(uid >= 10000 && uid % 100000 >= 10000 && uid != context.applicationInfo.uid) {
                    "Protected system or proxy UID: $name"
                }
                val owners = pm.getPackagesForUid(uid).orEmpty()
                require(owners.size == 1 && owners[0] == name) {
                    "Shared or unresolved UID cannot be blocked safely: $name"
                }
                val info = pm.getApplicationInfo(name, 0)
                // Don't automatically cut off privileged or system applications.
                // OEM-specific system restrictions require a separate verified policy.
                require(info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 &&
                    info.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0) {
                    "System package requires a separately reviewed policy: $name"
                }
                uid
            }.distinct().sorted()
    }

    fun setup(uids: List<Int>): String {
        require(uids.all { it >= 10000 && it % 100000 >= 10000 })
        if (uids.isEmpty()) return ""
        return buildString {
            for (cmd in listOf("iptables", "ip6tables")) {
                appendLine("$cmd -t filter -N $CHAIN 2>/dev/null || true")
                appendLine("$cmd -t filter -F $CHAIN")
                for (uid in uids.distinct().sorted()) {
                    appendLine("$cmd -t filter -A $CHAIN -m owner --uid-owner $uid -j REJECT")
                }
                appendLine("$cmd -t filter -D OUTPUT -j $CHAIN 2>/dev/null || true")
                appendLine("$cmd -t filter -I OUTPUT 1 -j $CHAIN")
            }
        }
    }

    fun teardown(): String = buildString {
        for (cmd in listOf("iptables", "ip6tables")) {
            appendLine("$cmd -t filter -D OUTPUT -j $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t filter -F $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t filter -X $CHAIN 2>/dev/null || true")
        }
    }
}

package com.v2ray.ang.root

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo

/**
 * Explicit app deny rules, independent of proxy/bypass selection.
 * Uses Android package identities at setup time; never guesses which OEM services are safe to block.
 * Scope: device OUTPUT while Root mode is active, not forwarded clients or IPC on behalf of apps.
 */
internal object RootAppFirewall {
    const val PREF_BLOCKED_PACKAGES = "local_root_firewall_blocked_packages"
    private const val CHAIN = "V2NG_PRIVACY_OUT"

    private val protectedPackages = setOf(
        "android", "com.android.systemui", "com.android.phone", "com.android.server.telecom",
        "com.android.settings", "com.android.providers.telephony", "com.android.networkstack",
        "com.android.networkstack.tethering", "com.google.android.networkstack",
        "com.google.android.networkstack.tethering", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.google.android.gms",
        "com.google.android.gsf", "com.sec.imsservice", "com.sec.epdg",
        "com.samsung.android.incallui", "com.samsung.android.app.telephonyui",
        "com.samsung.android.mcfserver"
    )
    private val protectedPermissions = setOf(
        "android.permission.MODIFY_PHONE_STATE", "android.permission.NETWORK_STACK",
        "android.permission.MAINLINE_NETWORK_STACK", "android.permission.CONNECTIVITY_INTERNAL",
        "android.permission.WRITE_SECURE_SETTINGS", "android.permission.CONTROL_INCALL_EXPERIENCE",
        "android.permission.BIND_IMS_SERVICE", "android.permission.BIND_TELECOM_CONNECTION_SERVICE"
    )

    internal fun parsePackages(value: String): Set<String> =
        value.split(',', ';', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun resolveBlockedUids(context: Context, packages: String, reviewedSystem: String = ""): List<Int> {
        val pm = context.packageManager
        val reviewed = parsePackages(reviewedSystem)
        return parsePackages(packages).map { name ->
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
                val isSystem = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                require(name !in protectedPackages && info.flags and ApplicationInfo.FLAG_PERSISTENT == 0) {
                    "Protected component: $name"
                }
                if (isSystem) {
                    require(name in reviewed) { "System package requires explicit review: $name" }
                    val permissions = pm.getPackageInfo(name, PackageManager.GET_PERMISSIONS)
                        .requestedPermissions.orEmpty()
                    require(permissions.none { it in protectedPermissions }) {
                        "System component holds protected capabilities: $name"
                    }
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

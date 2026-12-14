package com.v2ray.ang.root

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.v2ray.ang.AppConfig

/**
 * Root-only policy. Uses the Android network's declared capabilities, never a blanket
 * UID 1000/1001 exception or an assumed rmnet interface number.
 * A network snapshot cannot identify restricted networks hidden from this process.
 * Carrier exceptions are reconciled while a device Root session is running.
 */
internal object RootPrivacyPolicy {
    // New opt-in: never silently re-enable the incompatible legacy kill switch.
    const val PREF_EGRESS_GUARD = "local_root_marked_egress_guard_v3"
    const val PREF_SECURE_DNS = "local_root_secure_dns_v2"
    const val PREF_TRACKER_BLOCK = "local_root_tracker_block"
    const val PREF_TRACKER_ALLOW = "local_root_tracker_allow"
    const val PREF_REVIEWED_SYSTEM = "local_root_reviewed_system_packages"
    private const val CHAIN = "V2NG_EGRESS_OUT"
    const val IPV6_DNS_RELAY_PORT = 10553
    const val IPV6_DNS_RELAY_TAG = "root-v6-dns"

    /** The network stack may use its own APK UID on modular Android builds. */
    fun networkValidationUids(context: Context): List<Int> {
        val pm = context.packageManager
        val permissions = listOf("android.permission.NETWORK_STACK", "android.permission.MAINLINE_NETWORK_STACK")
        return pm.getInstalledApplications(0).filter { app ->
            app.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 &&
                permissions.any { pm.checkPermission(it, app.packageName) == android.content.pm.PackageManager.PERMISSION_GRANTED }
        }.map { it.uid }.distinct().sorted()
    }

    /** Null is an unavailable snapshot, not evidence that a carrier network disappeared. */
    fun rootCarrierSnapshot(context: Context): RootCarrierScope.Snapshot? {
        val root = RootShell.runScript(context, "privacy_carrier_networks.sh",
            "dumpsys connectivity | grep '^[[:space:]]*NetworkAgentInfo{network{'", timeoutSeconds = 6)
        val agents = root.output.lineSequence().filter { it.trimStart().startsWith("NetworkAgentInfo{network{") }.toList()
        return if (root.success && agents.isNotEmpty()) RootCarrierScope.parse(agents) else null
    }

    @Suppress("DEPRECATION")
    fun carrierInterfaces(context: Context): List<String> {
        // Restricted IMS/EIMS networks may be invisible to a non-privileged app.
        // Root reads only current NetworkAgentInfo lines; no raw dump is retained or uploaded.
        rootCarrierSnapshot(context)?.let { return it.interfaces }

        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val networkScopes = manager.allNetworks.mapNotNull { network ->
            val caps = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
            val iface = manager.getLinkProperties(network)?.interfaceName ?: return@mapNotNull null
            val restricted = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_IMS) ||
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_EIMS))
            iface to restricted
        }
        return exclusiveCarrierInterfaces(networkScopes)
    }

    internal fun parseCarrierInterfaces(lines: List<String>): List<String> {
        val scopes = lines.mapNotNull { line ->
            val iface = Regex("lp\\{\\{InterfaceName:\\s*([A-Za-z0-9_.-]+)").find(line)?.groupValues?.get(1)
                ?: return@mapNotNull null
            val network = line.substringAfter("nc{[", "")
            val transports = Regex("Transports:\\s*([^\\s]+)").find(network)?.groupValues?.get(1).orEmpty().split('&')
            val caps = Regex("Capabilities:\\s*([^\\s]+)").find(network)?.groupValues?.get(1).orEmpty().split('&')
            val restricted = "CELLULAR" in transports && "INTERNET" !in caps && ("IMS" in caps || "EIMS" in caps)
            iface to restricted
        }
        return exclusiveCarrierInterfaces(scopes)
    }

    private fun exclusiveCarrierInterfaces(scopes: List<Pair<String, Boolean>>): List<String> =
        scopes.groupBy({ it.first }, { it.second }).filter { (name, restricted) ->
            validInterface(name) && restricted.isNotEmpty() && restricted.all { it }
        }.keys.sorted()

    private fun validInterface(name: String): Boolean =
        name.matches(Regex("[A-Za-z0-9_.-]{1,15}")) && name != "lo" && name != AppConfig.ROOT_TUN_NAME

    fun carrierReturns(cmd: String, table: String, chain: String, interfaces: List<String>): String =
        buildString {
            interfaces.filter(::validInterface).distinct().forEach {
                appendLine("$cmd -t $table -A $chain -o $it -j RETURN")
            }
        }

    /**
     * Reject physical-interface egress for captured app traffic if policy routing fails.
     * DNS is rejected even for direct apps (except explicitly exempt tether DNS and
     * restricted carrier interfaces). The core UID is exempt to avoid proxy recursion.
     * Local networking is allowed; the app deny chain is independent and evaluated first.
     */
    fun setup(
        appUid: Int,
        perApp: Boolean,
        bypassApps: Boolean,
        selected: List<String>,
        lanShare: Boolean,
        carrier: List<String>,
        blockCapturedInternet: Boolean = true,
        protectDns: Boolean = true,
        validationUids: List<Int> = emptyList(),
    ): String = buildString {
        require(appUid > 0)
        val uids = selected.mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.distinct().sorted()
        for (cmd in listOf("iptables", "ip6tables")) {
            val rules = buildList {
                add("-o lo -j RETURN")
                add("-o ${AppConfig.ROOT_TUN_NAME} -j RETURN")
                add("-m owner --uid-owner $appUid -j RETURN")
                carrier.filter(::validInterface).distinct().forEach { add("-o $it -j RETURN") }
                if (!lanShare) add("-m owner --uid-owner ${AppConfig.ROOT_DNS_TETHER_UID} -j RETURN")
                if (protectDns) for (proto in listOf("udp", "tcp")) add("-p $proto --dport 53 -j REJECT")
                if (blockCapturedInternet) {
                    val local = if (cmd == "iptables") listOf(
                        "0.0.0.0/8", "10.0.0.0/8", "127.0.0.0/8", "169.254.0.0/16",
                        "172.16.0.0/12", "192.168.0.0/16", "224.0.0.0/4", "255.255.255.255/32"
                    ) else listOf("::1/128", "fe80::/10", "fc00::/7", "ff00::/8")
                    local.forEach { add("-d $it -j RETURN") }
                    if (cmd == "iptables") add("-p udp --sport 68 --dport 67 -j RETURN")
                    else add("-p udp --sport 546 --dport 547 -j RETURN")
                    // System infrastructure is not an ordinary app. Do not reject
                    // Android's bound network validation, native daemons or DHCP.
                    // Scope the guard to app UIDs of the current Android user.
                    val userBase = appUid / 100000 * 100000
                    val firstApp = userBase + 10000
                    val lastApp = userBase + 99999
                    validationUids.filter { it in firstApp..lastApp }.distinct().forEach {
                        add("-m owner --uid-owner $it -j RETURN")
                    }
                    if (perApp && !bypassApps) {
                        uids.filter { it in firstApp..lastApp }.forEach { add("-m owner --uid-owner $it -j REJECT") }
                    } else {
                        if (perApp) uids.forEach { add("-m owner --uid-owner $it -j RETURN") }
                        add("-m owner --uid-owner $firstApp-$lastApp -j REJECT")
                    }
                }
            }
            // A restore transaction replaces an already active policy without a flush-to-empty
            // window. No global OUTPUT flush, and no fall-through when restore fails.
            appendLine("if $cmd -t filter -C OUTPUT -j $CHAIN >/dev/null 2>&1; then")
            appendLine("V2NG_ADD_JUMP=''")
            appendLine("else")
            appendLine("V2NG_ADD_JUMP='-I OUTPUT 1 -j $CHAIN'")
            appendLine("fi")
            appendLine("${cmd}-restore --noflush <<V2NG_EOF")
            appendLine("*filter")
            appendLine(":$CHAIN - [0:0]")
            appendLine("-F $CHAIN")
            rules.forEach { appendLine("-A $CHAIN $it") }
            appendLine("${'$'}V2NG_ADD_JUMP")
            appendLine("COMMIT")
            appendLine("V2NG_EOF")
        }
    }

    /** Drop marked packets only if their final routed egress is not the TUN.
     * LOCAL_OUT hook state can retain the original output device even after mangle/OUTPUT
     * reroutes the skb. Checking that interface in filter/OUTPUT rejects valid traffic.
     * POSTROUTING receives the routed device. DROP is valid there; REJECT is not.
     * Unmarked direct outbounds and explicit bypasses retain their existing policy.
     */
    fun markedEgressGuard(mark: String, ipv6: Boolean): String = buildString {
        require(mark == "0x01000000/0x01000000")
        for (cmd in if (ipv6) listOf("iptables", "ip6tables") else listOf("iptables")) {
            appendLine("$cmd -t mangle -N $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t mangle -F $CHAIN")
            appendLine("$cmd -t mangle -A $CHAIN -m mark --mark $mark ! -o ${AppConfig.ROOT_TUN_NAME} -j DROP")
            appendLine("$cmd -t mangle -I POSTROUTING 1 -j $CHAIN")
            appendLine("$cmd -t mangle -C POSTROUTING -j $CHAIN")
        }
    }

    fun teardown(): String = buildString {
        for (cmd in listOf("iptables", "ip6tables")) {
            appendLine("while $cmd -t filter -C OUTPUT -j $CHAIN 2>/dev/null; do $cmd -t filter -D OUTPUT -j $CHAIN || exit 1; done")
            appendLine("$cmd -t filter -F $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t filter -X $CHAIN 2>/dev/null || true")
            // Remove both the legacy OUTPUT guard and the current final-egress guard.
            appendLine("while $cmd -t mangle -C POSTROUTING -j $CHAIN 2>/dev/null; do $cmd -t mangle -D POSTROUTING -j $CHAIN || exit 1; done")
            appendLine("$cmd -t mangle -F $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t mangle -X $CHAIN 2>/dev/null || true")
        }
    }
}

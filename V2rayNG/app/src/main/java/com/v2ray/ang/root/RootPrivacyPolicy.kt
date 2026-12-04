package com.v2ray.ang.root

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.v2ray.ang.AppConfig

/**
 * Root-only policy. Uses the Android network's declared capabilities, never a blanket
 * UID 1000/1001 exception or an assumed rmnet interface number.
 * A network snapshot cannot identify restricted networks hidden from this process.
 * Reconnect after a carrier network changes; this is not a persistent boot lockdown.
 */
internal object RootPrivacyPolicy {
    const val PREF_EGRESS_GUARD = "local_root_egress_guard"
    const val PREF_SECURE_DNS = "local_root_secure_dns"
    const val PREF_TRACKER_BLOCK = "local_root_tracker_block"
    const val PREF_TRACKER_ALLOW = "local_root_tracker_allow"
    const val PREF_REVIEWED_SYSTEM = "local_root_reviewed_system_packages"
    private const val CHAIN = "V2NG_EGRESS_OUT"

    @Suppress("DEPRECATION")
    fun carrierInterfaces(context: Context): List<String> {
        // Restricted IMS/EIMS networks may be invisible to a non-privileged app.
        // Root reads only current NetworkAgentInfo lines; no raw dump is retained or uploaded.
        val root = RootShell.runScript(context, "privacy_carrier_networks.sh",
            "dumpsys connectivity | grep '^[[:space:]]*NetworkAgentInfo{network{'")
        val agents = root.output.lineSequence().filter { it.trimStart().startsWith("NetworkAgentInfo{network{") }.toList()
        if (root.success && agents.isNotEmpty()) return parseCarrierInterfaces(agents)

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
            val iface = Regex("lp\\\\{\\\\{InterfaceName:\\\\s*([A-Za-z0-9_.-]+)").find(line)?.groupValues?.get(1)
                ?: return@mapNotNull null
            val network = line.substringAfter("nc{[", "")
            val transports = Regex("Transports:\\\\s*([^\\\\s]+)").find(network)?.groupValues?.get(1).orEmpty().split('&')
            val caps = Regex("Capabilities:\\\\s*([^\\\\s]+)").find(network)?.groupValues?.get(1).orEmpty().split('&')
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
    ): String = buildString {
        require(appUid > 0)
        val uids = selected.mapNotNull { it.toIntOrNull() }.filter { it >= 0 }.distinct().sorted()
        for (cmd in listOf("iptables", "ip6tables")) {
            appendLine("$cmd -t filter -N $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t filter -F $CHAIN")
            appendLine("$cmd -t filter -A $CHAIN -o lo -j RETURN")
            appendLine("$cmd -t filter -A $CHAIN -o ${AppConfig.ROOT_TUN_NAME} -j RETURN")
            appendLine("$cmd -t filter -A $CHAIN -m owner --uid-owner $appUid -j RETURN")
            append(carrierReturns(cmd, "filter", CHAIN, carrier))
            if (!lanShare) {
                appendLine("$cmd -t filter -A $CHAIN -m owner --uid-owner ${AppConfig.ROOT_DNS_TETHER_UID} -j RETURN")
            }
            for (proto in listOf("udp", "tcp")) {
                appendLine("$cmd -t filter -A $CHAIN -p $proto --dport 53 -j REJECT")
            }
            val local = if (cmd == "iptables") listOf(
                "0.0.0.0/8", "10.0.0.0/8", "127.0.0.0/8", "169.254.0.0/16",
                "172.16.0.0/12", "192.168.0.0/16", "224.0.0.0/4", "255.255.255.255/32"
            ) else listOf("::1/128", "fe80::/10", "fc00::/7", "ff00::/8")
            local.forEach { appendLine("$cmd -t filter -A $CHAIN -d $it -j RETURN") }
            if (cmd == "iptables") {
                appendLine("$cmd -t filter -A $CHAIN -p udp --sport 68 --dport 67 -j RETURN")
            } else {
                appendLine("$cmd -t filter -A $CHAIN -p udp --sport 546 --dport 547 -j RETURN")
            }
            if (perApp && !bypassApps) {
                uids.forEach { appendLine("$cmd -t filter -A $CHAIN -m owner --uid-owner $it -j REJECT") }
            } else {
                if (perApp) uids.forEach { appendLine("$cmd -t filter -A $CHAIN -m owner --uid-owner $it -j RETURN") }
                appendLine("$cmd -t filter -A $CHAIN -j REJECT")
            }
            appendLine("$cmd -t filter -D OUTPUT -j $CHAIN 2>/dev/null || true")
            appendLine("$cmd -t filter -I OUTPUT 1 -j $CHAIN")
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

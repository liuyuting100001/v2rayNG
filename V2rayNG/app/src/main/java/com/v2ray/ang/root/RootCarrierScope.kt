package com.v2ray.ang.root

import com.v2ray.ang.AppConfig
import java.net.InetAddress

/** Only carrier-only IMS/EIMS networks and their advertised SIP peers are eligible. */
internal object RootCarrierScope {
    data class Snapshot(val interfaces: List<String>, val peers: List<String>) {
        fun union(other: Snapshot) = Snapshot((interfaces + other.interfaces).distinct().sorted(),
            (peers + other.peers).distinct().sorted())
    }

    fun parse(agents: List<String>): Snapshot {
        val interfaces = RootPrivacyPolicy.parseCarrierInterfaces(agents)
        val peers = agents.flatMap { line ->
            val iface = Regex("lp\\{\\{InterfaceName:\\s*([A-Za-z0-9_.-]+)").find(line)?.groupValues?.get(1)
            if (iface !in interfaces) emptyList() else {
                Regex("PcscfAddresses:\\s*\\[([^\\]]*)\\]", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.get(1).orEmpty().split(Regex("[,\\s]+"))
                    .mapNotNull { numericAddress(it.trimStart('/')) }
            }
        }.distinct().sorted()
        return Snapshot(interfaces, peers)
    }

    private fun numericAddress(value: String): String? {
        if (value.contains(':')) {
            if (!value.matches(Regex("[0-9A-Fa-f:.]+"))) return null
            return runCatching { InetAddress.getByName(value).hostAddress }.getOrNull()?.takeIf { ':' in it }
        }
        val pieces = value.split('.')
        if (pieces.size != 4 || pieces.any { !it.matches(Regex("[0-9]{1,3}")) || it.toInt() !in 0..255 }) return null
        return pieces.joinToString(".") { it.toInt().toString() }
    }

    private fun specs(fw: String, snapshot: Snapshot): List<String> = buildList {
        snapshot.interfaces.filter { it.matches(Regex("[A-Za-z0-9_.-]{1,15}")) && it != "lo" && it != AppConfig.ROOT_TUN_NAME }
            .forEach { add("-o $it -j RETURN") }
        // Samsung IMS can run under the shared system UID. Exempt only carrier-advertised
        // P-CSCF destinations for the telephony/system UIDs, not their general Internet traffic.
        snapshot.peers.mapNotNull(::numericAddress).filter { (':' in it) == (fw == "ip6tables") }.forEach { peer ->
            for (uid in listOf(1000, 1001)) add("-d $peer -m owner --uid-owner $uid -j RETURN")
        }
    }.distinct()

    /** Update existing app-owned chains in place; never recreate a stopped session or flush a chain. */
    fun reconcile(previous: Snapshot, current: Snapshot): String = buildString {
        appendLine("failed=0")
        appendLine("""
carrier_remove() {
    fw="${'$'}1"; table="${'$'}2"; chain="${'$'}3"; shift 3
    i=0
    while "${'$'}fw" -w 2 -t "${'$'}table" -C "${'$'}chain" "${'$'}@" 2>/dev/null; do
        "${'$'}fw" -w 2 -t "${'$'}table" -D "${'$'}chain" "${'$'}@" || { failed=1; break; }
        i=${'$'}((i+1)); if [ "${'$'}i" -ge 16 ]; then failed=1; break; fi
    done
}
carrier_add() {
    fw="${'$'}1"; table="${'$'}2"; chain="${'$'}3"; shift 3
    "${'$'}fw" -w 2 -t "${'$'}table" -C "${'$'}chain" "${'$'}@" 2>/dev/null ||
        "${'$'}fw" -w 2 -t "${'$'}table" -I "${'$'}chain" 1 "${'$'}@" || failed=1
}
""".trimIndent())
        val capture = AppConfig.ROOT_IPTABLES_CHAIN
        val dns = AppConfig.ROOT_DNS_OUT_CHAIN
        for ((fw, table, chain) in listOf(
            Triple("iptables", "mangle", capture), Triple("ip6tables", "mangle", capture),
            Triple("ip6tables", "filter", AppConfig.ROOT_V6_CHAIN),
            Triple("ip6tables", "filter", dns), Triple("ip6tables", "nat", dns))) {
            val old = specs(fw, previous)
            val desired = specs(fw, current)
            appendLine("rules=\$($fw -w 2 -t $table -S $chain 2>&1)")
            appendLine("if [ \$? -eq 0 ]; then")
            (old - desired.toSet()).forEach { appendLine("carrier_remove $fw $table $chain $it") }
            // Check every desired rule when retrying, including those installed during startup.
            desired.forEach { appendLine("carrier_add $fw $table $chain $it") }
            appendLine("elif ! printf '%s\\n' \"\$rules\" | grep -qiE 'No chain/target/match|Table does not exist'; then failed=1; fi")
        }
        appendLine("exit \"${'$'}failed\"")
    }
}

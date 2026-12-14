package com.v2ray.ang.root

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RootProxyManagerTest {

    @Test
    fun `IPv6 LAN forwarding disables jumbo and TSO`() {
        val config = RootProxyManager.buildHevConfig(null, null, 10808, true, 1500, true)

        assertTrue(config.contains("  offload:\n    jumbo: false\n"))
        assertTrue(config.contains("  multi-queue: true\n"))
        assertTrue(config.contains("    tso: false\n"))
        assertFalse(config.contains("uso:"))
    }

    @Test
    fun `local root keeps default offloads and configured MTU`() {
        val config = RootProxyManager.buildHevConfig(null, null, 10808, true, 8500, false)

        assertFalse(config.contains("offload:"))
        assertTrue(config.contains("  mtu: 8500\n"))
        assertTrue(config.contains("  ipv6:"))
    }

    @Test
    fun `LAN offload guard preserves IPv4 only and quoted authentication`() {
        val config = RootProxyManager.buildHevConfig("user'name", "pa'ss", 10809, false, 1500, true)

        assertTrue(config.contains("  offload:\n    jumbo: false\n"))
        assertFalse(config.contains("tso:"))
        assertFalse(config.contains("  ipv6:"))
        assertTrue(config.contains("  port: 10809\n"))
        assertTrue(config.contains("  username: 'user''name'\n"))
        assertTrue(config.contains("  password: 'pa''ss'\n"))
    }

    @Test
    fun `single quotes are escaped in YAML scalars`() {
        assertEquals("'user''name'", "user'name".toSingleQuotedYamlScalar())
        assertEquals("'pa''''ss'", "pa''ss".toSingleQuotedYamlScalar())
    }

    @Test
    fun `multiline credentials remain inside the YAML scalar`() {
        val credential = "user\nHEVCFG\ntouch /data/local/tmp/injected"

        assertEquals("'user\nHEVCFG\ntouch /data/local/tmp/injected'", credential.toSingleQuotedYamlScalar())
    }

    @Test
    fun `tether DNS bypasses the hijack only without LAN sharing`() {
        val tether = "-m owner --uid-owner 1052 -j RETURN"
        val off = RootProxyManager.buildMangleMarking("iptables", 10100, false, false, emptyList(), false)
        val on = RootProxyManager.buildMangleMarking("iptables", 10100, false, false, emptyList(), true)

        assertTrue(off.indexOf(tether) in 0 until off.indexOf("--dport 53"))
        assertFalse(on.contains(tether))
    }

    @Test
    fun `capture preserves Android network marks and only marks TCP and UDP`() {
        for (family in listOf("iptables", "ip6tables")) {
            val script = RootProxyManager.buildMangleMarking(family, 10100, false, false, emptyList(), false)
            val marking = script.lineSequence().filter { it.contains("--set-xmark") }.toList()
            assertTrue(marking.isNotEmpty())
            assertTrue(marking.all { it.endsWith("--set-xmark 0x01000000/0x01000000") })
            assertTrue(marking.all { it.contains("-p tcp ") || it.contains("-p udp ") })
        }
    }

    @Test
    fun `fallback rule applies only to marked packets after the proxy route`() {
        assertEquals("ip rule add fwmark 0x01000000/0x01000000 priority 1001 unreachable",
            RootProxyManager.markedRouteFallback("ip"))
        assertEquals("ip -6 rule add fwmark 0x01000000/0x01000000 priority 1001 unreachable",
            RootProxyManager.markedRouteFallback("ip -6"))
    }


    @Test
    fun `local root keeps upstream TCP fast open`() {
        val config = RootProxyManager.buildHevConfig(null, null, 10808, true, 1500, false)
        assertTrue(config.contains("tcp-fastopen: true"))
        assertFalse(config.contains("offload:"))
    }

    @Test
    fun `guard drops only marked traffic outside tun at final egress`() {
        val rules = RootPrivacyPolicy.markedEgressGuard("0x01000000/0x01000000", true)
        val drops = rules.lineSequence().filter { it.endsWith("-j DROP") }.toList()
        assertEquals(listOf(
            "iptables -t mangle -A V2NG_EGRESS_OUT -m mark --mark 0x01000000/0x01000000 ! -o utun7788 -j DROP",
            "ip6tables -t mangle -A V2NG_EGRESS_OUT -m mark --mark 0x01000000/0x01000000 ! -o utun7788 -j DROP",
        ), drops)
        assertTrue(rules.contains("iptables -t mangle -I POSTROUTING 1 -j V2NG_EGRESS_OUT"))
        assertTrue(rules.contains("ip6tables -t mangle -I POSTROUTING 1 -j V2NG_EGRESS_OUT"))
        assertFalse(rules.contains("-t filter"))
        assertFalse(rules.contains("--uid-owner"))
        assertFalse(rules.contains("-j REJECT"))
    }


    @Test
    fun `IPv4 only root mode preserves DHCPv6 unicast renewal`() {
        val rules = RootProxyManager.buildV6Blackhole(10100, false, false, emptyList())
        val renewal = "--sport 546 --dport 547 -j RETURN"
        assertTrue(rules.indexOf(renewal) in 0 until rules.indexOf("-j REJECT"))
    }
    @org.junit.jupiter.api.Test
    fun `HEV retirement requires executable plus tunnel or config ownership`() {
        val script = RootCleanupPolicy.retireHev("utun7788", "/data/test/tun2socks.yml", "/data/test/tun2socks.pid")
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("fdinfo"))
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("owns_hev"))
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("deleted"))
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("kill -9"))
        val check = RootCleanupPolicy.verify("utun7788", "2024", listOf("CORE_FILTER"))
        org.junit.jupiter.api.Assertions.assertTrue(check.contains("Table does not exist"))
        org.junit.jupiter.api.Assertions.assertTrue(check.contains("ROOT_CLEANUP: incomplete"))
        assertTrue(check.contains("check_clean"))
        assertTrue(check.contains("FIB table does not exist"))
        assertTrue(check.contains("^-N"))
        assertTrue(check.contains("lookup"))
        val cleanup = RootCleanupPolicy.removeOwnedFirewall("utun7788", "CORE_FILTER", "CORE6_FILTER",
            "CORE_DNS_OUT", "CORE_DNS", "CORE_FWD", "CORE6_FWD", "CORE6_PRE")
        assertTrue(cleanup.contains("read_owned_table"))
        assertTrue(cleanup.contains("grep -Fxq"))
        assertTrue(cleanup.contains("remove_owned_chain iptables mangle OUTPUT CORE_FILTER"))
        assertFalse(cleanup.contains("-F OUTPUT"))
    }

    @Test
    fun `batch keeps exact capture rules and only touches owned chain`() {
        val original = RootProxyManager.buildMangleMarking("iptables", 10100, false, false, emptyList(), false, listOf("rmnet_data1"))
        val batch = batchOwnedChain(original, "iptables", "mangle", "CORE_FILTER")
        val transaction = batch.substringAfter("*mangle\n").substringBefore("COMMIT")
        val expected = original.lineSequence().filter { it.startsWith("iptables -t mangle -A CORE_FILTER ") }
            .map { it.removePrefix("iptables -t mangle ") }.toList()
        assertEquals(expected, transaction.lineSequence().filter { it.startsWith("-A CORE_FILTER ") }.toList())
        assertTrue(transaction.contains("-A OUTPUT -j CORE_FILTER"))
        assertTrue(batch.contains("--noflush -w 1"))
        assertFalse(transaction.contains("-F OUTPUT"))
        assertEquals(original + "echo unexpected\n", batchOwnedChain(original + "echo unexpected\n", "iptables", "mangle", "CORE_FILTER"))
    }

    @Test
    fun `cleanup has bounded owned transactions and failure stage`() {
        val script = RootCleanupPolicy.removeOwnedFirewall("utun7788", "CORE_FILTER", "CORE6_FILTER",
            "CORE_DNS_OUT", "CORE_DNS", "CORE_FWD", "CORE6_FWD", "CORE6_PRE")
        assertTrue(script.contains("--noflush -w 1"))
        assertTrue(script.contains("timeout -s TERM -k 1 3"))
        assertTrue(script.contains("ROOT_STAGE: cleanup"))
        assertTrue(script.contains("ROOT_CLEANUP: restore failed"))
        assertTrue(script.contains("cleanup_failed=1; snapshot=\"\"; return 0"))
        assertFalse(script.contains("exit 1"))
        assertFalse(script.contains("-F OUTPUT"))
    }

    @Test
    fun `HEV polling uses process generation and does not repeat ownership scans`() {
        val script = RootCleanupPolicy.retireHev("utun7788", "/data/test/tun2socks.yml", "/data/test/tun2socks.pid")
        assertTrue(script.contains("hev_identity()"))
        assertTrue(script.contains("/stat"))
        assertTrue(script.contains("hev_seen"))
        assertTrue(script.contains("same_hev"))
        assertTrue(script.contains("sleep 0.02"))
        assertTrue(script.contains("sleep 0.025"))
        assertFalse(script.contains("while owns_hev"))
        assertTrue(script.indexOf("owns_hev \"\$pid\" && same_hev") < script.indexOf("kill \"\$pid\""))
    }

    @Test
    fun `cleanup phase parser reports completed monotonic intervals only`() {
        val log = """
            ROOT_PHASE: preflight 100.00
            ROOT_PHASE: firewall 100.10
            ROOT_PHASE: routing 100.35
            ROOT_PHASE: hev 100.40
            unrelated text
            ROOT_PHASE: tun 100.60
        """.trimIndent()
        assertEquals(listOf("preflight" to 100L, "firewall" to 250L,
            "routing" to 50L, "hev" to 200L), completedRootPhases(log))
        assertTrue(completedRootPhases("ROOT_PHASE: hev 12.00\nROOT_PHASE: done 11.00").isEmpty())
    }

    @Test
    fun `cleanup batches chains within a table and flushes the final transaction`() {
        val script = RootCleanupPolicy.removeOwnedFirewall("utun7788", "CORE_FILTER", "CORE6_FILTER",
            "CORE_DNS_OUT", "CORE_DNS", "CORE_FWD", "CORE6_FWD", "CORE6_PRE")
        assertTrue(script.contains("flush_owned_batch()"))
        assertTrue(script.contains("read_owned_table() {\n    flush_owned_batch"))
        assertTrue(script.trimEnd().endsWith("flush_owned_batch"))
        assertTrue(script.contains("--noflush -w 1"))
        assertFalse(script.contains("-F OUTPUT"))
    }

    @Test
    fun `fast verification requires all tables and retains legacy fallback`() {
        val script = RootCleanupPolicy.inspect("utun7788", "2024", listOf("CORE_FILTER"))
        assertTrue(script.contains("verify_saved_tables()"))
        assertTrue(script.contains("readlink -f"))
        assertTrue(script.contains("seen[\"mangle\"] != 1"))
        assertTrue(script.contains("seen[\"filter\"] != 1"))
        assertTrue(script.contains("seen[\"nat\"] != 1"))
        assertTrue(script.contains("case \"\$saved_rc\" in 0) continue ;; 1) return 1 ;; esac"))
        assertTrue(script.contains("for table in mangle filter nat"))
        assertTrue(script.contains("Table does not exist"))
        assertTrue(script.contains("route show table"))
    }

    @Test
    fun `IPv6 DNS redirect preserves carrier and loopback while protecting both DNS transports`() {
        val nat = RootProxyManager.buildV6DnsPolicy("nat", 10765, false, false,
            emptyList(), false, listOf("rmnet_data1"))
        val guard = RootProxyManager.buildV6DnsPolicy("filter", 10765, false, false,
            emptyList(), false, listOf("rmnet_data1"))
        for (script in listOf(nat, guard)) {
            assertTrue(script.contains("-o lo -j RETURN"))
            assertTrue(script.contains("-o rmnet_data1 -j RETURN"))
            assertTrue(script.contains("--uid-owner 1001 -j RETURN"))
            assertFalse(script.contains("--uid-owner 1000 -j RETURN"))
            assertTrue(script.contains("-I OUTPUT 1 -j CORE_DNS_OUT"))
            assertFalse(script.contains("--dport 5353"))
            assertFalse(script.contains("-F OUTPUT"))
        }
        for (proto in listOf("tcp", "udp")) {
            assertTrue(nat.contains("-p $proto --dport 53 -j REDIRECT --to-ports 10553"))
            assertTrue(guard.contains("-p $proto --dport 53 -j REJECT"))
        }
        val bypass = RootProxyManager.buildV6DnsPolicy("nat", 10765, true, true,
            listOf("10420"), false, emptyList())
        assertTrue(bypass.indexOf("--uid-owner 10420 -j RETURN") < bypass.indexOf("--dport 53"))
        val cleanup = RootCleanupPolicy.removeOwnedFirewall("utun7788", "CORE_FILTER", "CORE6_FILTER",
            "CORE_DNS_OUT", "CORE_DNS", "CORE_FWD", "CORE6_FWD", "CORE6_PRE")
        assertTrue(cleanup.contains("remove_owned_chain ip6tables filter OUTPUT CORE_DNS_OUT"))
        assertTrue(cleanup.contains("remove_owned_chain ip6tables nat OUTPUT CORE_DNS_OUT"))
    }
    @Test
    fun `cleanup retry can bypass restore batching without flushing global chains`() {
        val script = RootCleanupPolicy.removeOwnedFirewall("utun7788", "CORE_FILTER", "CORE6_FILTER",
            "CORE_DNS_OUT", "CORE_DNS", "CORE_FWD", "CORE6_FWD", "CORE6_PRE", allowBatch = false)
        assertTrue(script.contains("V2NG_CLEANUP_BATCH=0"))
        assertTrue(script.contains("remove_owned_chain iptables mangle OUTPUT CORE_FILTER"))
        assertFalse(script.contains("-F OUTPUT"))
    }
}

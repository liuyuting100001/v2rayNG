package com.v2ray.ang.root

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RootPrivacyPolicyTest {
    @Test fun carrierNetworkMustBeRestrictedAndExclusive() {
        val ims = "NetworkAgentInfo{network{1} lp{{InterfaceName: rmnet_data2 }} nc{[ Transports: CELLULAR Capabilities: IMS&MMTEL]}"
        val internet = "NetworkAgentInfo{network{2} lp{{InterfaceName: rmnet_data2 }} nc{[ Transports: CELLULAR Capabilities: INTERNET]}"
        assertEquals(listOf("rmnet_data2"), RootPrivacyPolicy.parseCarrierInterfaces(listOf(ims)))
        assertTrue(RootPrivacyPolicy.parseCarrierInterfaces(listOf(ims, internet)).isEmpty())
    }

    @Test fun guardRejectsOrdinaryDnsBeforeDirectAppExemption() {
        val script = RootPrivacyPolicy.setup(11000, true, true, listOf("11001"), false, listOf("rmnet_data2"))
        for (chunk in script.split("*filter").drop(1)) {
            assertTrue(chunk.contains("-p udp --dport 53 -j REJECT"))
            assertTrue(chunk.indexOf("--dport 53 -j REJECT") < chunk.indexOf("--uid-owner 11001 -j RETURN"))
            assertTrue(chunk.contains("-o rmnet_data2 -j RETURN"))
            assertFalse(chunk.contains("-F OUTPUT"))
        }
    }

    @Test fun dnsOnlyModeDoesNotRejectAllTraffic() {
        val script = RootPrivacyPolicy.setup(11000, false, false, emptyList(), false, emptyList(), false)
        assertFalse(script.lineSequence().any { it == "-A V2NG_EGRESS_OUT -j REJECT" })
        assertTrue(script.contains("--dport 53 -j REJECT"))
    }

    @Test fun appEgressGuardPreservesNetworkInfrastructureAndDoesNotEnableDnsRejection() {
        val script = RootPrivacyPolicy.setup(11000, false, false, emptyList(), false, emptyList(),
            blockCapturedInternet = true, protectDns = false, validationUids = listOf(1073, 11002))
        for (chunk in script.split("*filter").drop(1)) {
            assertTrue(chunk.contains("--uid-owner 10000-99999 -j REJECT"))
            assertTrue(chunk.contains("--uid-owner 11002 -j RETURN"))
            assertTrue(chunk.indexOf("--uid-owner 11002 -j RETURN") < chunk.indexOf("--uid-owner 10000-99999 -j REJECT"))
            assertFalse(chunk.contains("--dport 53 -j REJECT"))
            assertFalse(chunk.lineSequence().any { it == "-A V2NG_EGRESS_OUT -j REJECT" })
        }
    }

    @Test fun egressGuardRespectsExplicitDirectAppSelection() {
        val script = RootPrivacyPolicy.setup(11000, true, true, listOf("11001"), false, emptyList(),
            protectDns = false)
        assertTrue(script.indexOf("--uid-owner 11001 -j RETURN") < script.indexOf("--uid-owner 10000-99999 -j REJECT"))
        val selected = RootPrivacyPolicy.setup(11000, true, false, listOf("11001", "1000"), false, emptyList(),
            protectDns = false)
        assertTrue(selected.contains("--uid-owner 11001 -j REJECT"))
        assertFalse(selected.contains("--uid-owner 1000 -j REJECT"))
        assertFalse(selected.contains("--uid-owner 10000-99999 -j REJECT"))
    }

    @Test fun trackerExceptionsRemoveParentAndChild() {
        val domains = sequenceOf("example.com", "a.example.com", "# comment", "tracking.test", "127.0.0.1")
        assertEquals(listOf("tracking.test"), RootTrackerPolicy.parse(domains, "a.example.com"))
    }

    @Test fun onlyLiteralSdkNamespacesAreAccepted() {
        assertEquals("com.example.sdk", RootAppAudit.literalNamespace("com.example.sdk."))
        assertEquals("com.example.sdk", RootAppAudit.literalNamespace("^com\\.example\\.sdk"))
        assertNull(RootAppAudit.literalNamespace("com.example.*"))
        assertNull(RootAppAudit.literalNamespace("com.example.(a|b)"))
    }

    @Test fun markedGuardUsesFinalEgressForBothAddressFamilies() {
        val mark = "0x01000000/0x01000000"
        val script = RootPrivacyPolicy.markedEgressGuard(mark, true)
        for (cmd in listOf("iptables", "ip6tables")) {
            assertTrue(script.lineSequence().any { it == "$cmd -t mangle -I POSTROUTING 1 -j V2NG_EGRESS_OUT" })
            assertTrue(script.lineSequence().any {
                it == "$cmd -t mangle -A V2NG_EGRESS_OUT -m mark --mark $mark ! -o utun7788 -j DROP"
            })
            assertTrue(script.lineSequence().any { it == "$cmd -t mangle -C POSTROUTING -j V2NG_EGRESS_OUT" })
        }
        assertFalse(script.contains("-t filter"))
        assertFalse(script.contains("-j REJECT"))
        assertFalse(RootPrivacyPolicy.markedEgressGuard(mark, false).contains("ip6tables"))
    }

    @Test fun teardownRemovesBothLegacyAndFinalEgressGuards() {
        val script = RootPrivacyPolicy.teardown()
        for (cmd in listOf("iptables", "ip6tables")) {
            assertTrue(script.contains("$cmd -t filter -D OUTPUT -j V2NG_EGRESS_OUT"))
            assertTrue(script.contains("$cmd -t mangle -D POSTROUTING -j V2NG_EGRESS_OUT"))
            assertTrue(script.contains("$cmd -t mangle -X V2NG_EGRESS_OUT"))
        }
        assertFalse(script.contains("-F OUTPUT"))
        assertFalse(script.contains("-F POSTROUTING"))
    }
}

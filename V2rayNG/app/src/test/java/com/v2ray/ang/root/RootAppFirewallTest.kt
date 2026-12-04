package com.v2ray.ang.root

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class RootAppFirewallTest {
    @Test
    fun emptyPolicyDoesNotInstallRules() {
        assertEquals("", RootAppFirewall.setup(emptyList()))
    }

    @Test
    fun denyRulesApplyToBothFamiliesOncePerUid() {
        val rules = RootAppFirewall.setup(listOf(10398, 10619, 10398))
        for (command in listOf("iptables", "ip6tables")) {
            assertTrue(rules.contains("$command -t filter -I OUTPUT 1 -j V2NG_PRIVACY_OUT"))
            assertEquals(1, rules.lineSequence().count {
                it == "$command -t filter -A V2NG_PRIVACY_OUT -m owner --uid-owner 10398 -j REJECT"
            })
            assertTrue(rules.contains("$command -t filter -A V2NG_PRIVACY_OUT -m owner --uid-owner 10619 -j REJECT"))
        }
        assertFalse(rules.contains("-F OUTPUT"))
    }

    @Test
    fun rejectReservedAndSystemUids() {
        for (uid in listOf(0, 1000, 1001, 2000, 101000)) {
            assertThrows(IllegalArgumentException::class.java) {
                RootAppFirewall.setup(listOf(uid))
            }
        }
    }

    @Test
    fun teardownOnlyTouchesOwnedChain() {
        val rules = RootAppFirewall.teardown()
        for (command in listOf("iptables", "ip6tables")) {
            assertTrue(rules.contains("$command -t filter -D OUTPUT -j V2NG_PRIVACY_OUT"))
            assertTrue(rules.contains("$command -t filter -X V2NG_PRIVACY_OUT"))
        }
        assertFalse(rules.contains("-F OUTPUT"))
    }
}

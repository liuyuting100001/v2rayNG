package com.v2ray.ang.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManagedDnsPolicyTest {
    @Test
    fun ipv4OnlyDeviceTunnelsUseIPv4Dns() {
        assertEquals("UseIPv4", ManagedDnsPolicy.queryStrategy(true, false, false))
        assertEquals("UseIPv4", ManagedDnsPolicy.queryStrategy(false, true, false))
    }

    @Test
    fun dualStackAndProxyOnlyRetainUpstreamDefault() {
        assertNull(ManagedDnsPolicy.queryStrategy(true, false, true))
        assertNull(ManagedDnsPolicy.queryStrategy(false, true, true))
        assertNull(ManagedDnsPolicy.queryStrategy(false, false, false))
    }
}

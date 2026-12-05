package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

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

    @Test
    fun fakeDnsRequiresLocalInterceptionAndDoesNotPoisonRootDirectApps() {
        assertEquals(false, ManagedDnsPolicy.fakeDnsEnabled(false, true, false, false))
        assertEquals(false, ManagedDnsPolicy.fakeDnsEnabled(true, false, true, false))
        assertEquals(false, ManagedDnsPolicy.fakeDnsEnabled(true, true, true, true))
        assertEquals(true, ManagedDnsPolicy.fakeDnsEnabled(true, true, true, false))
        assertEquals(true, ManagedDnsPolicy.fakeDnsEnabled(true, true, false, true))
    }

    @Test
    fun tunnelRequiresSocksUdpEvenWhenLocalProxySettingIsDisabled() {
        assertEquals(true, ManagedDnsPolicy.socksUdpEnabled(false, true))
        assertEquals(false, ManagedDnsPolicy.socksUdpEnabled(false, false))
        assertEquals(true, ManagedDnsPolicy.socksUdpEnabled(true, false))
    }

    @Test
    fun ipv4VpnDoesNotAdvertiseIpv6Dns() {
        val configured = listOf("1.1.1.1", "2606:4700:4700::1111")
        assertEquals(listOf("1.1.1.1"), ManagedDnsPolicy.vpnDnsServers(configured, false, "8.8.8.8"))
        assertEquals(configured, ManagedDnsPolicy.vpnDnsServers(configured, true, "8.8.8.8"))
        assertEquals(listOf("8.8.8.8"), ManagedDnsPolicy.vpnDnsServers(configured.drop(1), false, "8.8.8.8"))
    }
}

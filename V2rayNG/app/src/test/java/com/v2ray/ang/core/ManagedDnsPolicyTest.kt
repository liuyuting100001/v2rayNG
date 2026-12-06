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
    @Test
    fun `domestic encrypted resolver never includes plaintext DNS`() {
        assertEquals(listOf("https://dns.alidns.com/dns-query"), ManagedDnsPolicy.domesticEncryptedResolvers())
    }

    @org.junit.jupiter.api.Test
    fun `disabled IPv6 constrains proxy targets but not proxy only mode`() {
        org.junit.jupiter.api.Assertions.assertEquals("ForceIPv4", ManagedDnsPolicy.proxyTargetStrategy(
            ManagedDnsPolicy.ipv4Only(true, false, false)))
        org.junit.jupiter.api.Assertions.assertNull(ManagedDnsPolicy.proxyTargetStrategy(
            ManagedDnsPolicy.ipv4Only(false, false, false)))
        org.junit.jupiter.api.Assertions.assertEquals(listOf("https://8.8.8.8/dns-query", "https://1.1.1.1/dns-query"),
            ManagedDnsPolicy.encryptedResolvers())
    }

    @Test
    fun rootGuardChangesOnlyUnrestrictedDirectDefaults() {
        val default = com.v2ray.ang.dto.V2rayConfig.RoutingBean.RulesBean(
            port = "0-65535", outboundTag = "direct")
        CoreConfigManager.protectRootDefaultRoute(default, null)
        assertEquals("proxy", default.outboundTag)
        val balanced = default.copy(outboundTag = "direct")
        CoreConfigManager.protectRootDefaultRoute(balanced, "test-balancer")
        assertNull(balanced.outboundTag)
        assertEquals("test-balancer", balanced.balancerTag)
        val explicit = listOf(
            default.copy(outboundTag = "direct", domain = listOf("geosite:cn")),
            default.copy(outboundTag = "direct", ip = listOf("geoip:cn")),
            default.copy(outboundTag = "direct", ip = listOf("geoip:private")),
            default.copy(outboundTag = "direct", port = "443"),
            default.copy(outboundTag = "direct", process = listOf("10420")),
            default.copy(outboundTag = "direct", network = "udp")
        )
        explicit.forEach { rule ->
            CoreConfigManager.protectRootDefaultRoute(rule, null)
            assertEquals("direct", rule.outboundTag)
        }
    }

    @Test
    fun fastConnectionRequiresPatchedCoreAndCompatibleTransport() {
        val outbound = com.v2ray.ang.dto.V2rayConfig.OutboundBean(
            protocol = "vless",
            settings = com.v2ray.ang.dto.V2rayConfig.OutboundBean.OutSettingsBean(encryption = "none"),
            streamSettings = com.v2ray.ang.dto.V2rayConfig.OutboundBean.StreamSettingsBean(
                network = "tcp", security = "reality"))
        CoreConfigManager.configureSafePreconnect(outbound, true, true)
        assertEquals(1, outbound.settings?.testpre)
        CoreConfigManager.configureSafePreconnect(outbound, false, true)
        assertNull(outbound.settings?.testpre)
        CoreConfigManager.configureSafePreconnect(outbound, true, false)
        assertNull(outbound.settings?.testpre)
        outbound.streamSettings?.network = "xhttp"
        CoreConfigManager.configureSafePreconnect(outbound, true, true)
        assertNull(outbound.settings?.testpre)
        outbound.streamSettings?.network = "raw"
        outbound.mux?.enabled = true
        CoreConfigManager.configureSafePreconnect(outbound, true, true)
        assertNull(outbound.settings?.testpre)
        outbound.mux?.enabled = false
        CoreConfigManager.configureSafePreconnect(outbound, true, true)
        assertEquals(1, outbound.settings?.testpre)
    }
}

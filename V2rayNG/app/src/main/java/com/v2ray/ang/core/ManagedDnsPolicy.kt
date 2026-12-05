package com.v2ray.ang.core

/** Address-family policy for generated device-tunnel DNS configurations. */
internal object ManagedDnsPolicy {
    fun ipv4Only(rootMode: Boolean, vpnMode: Boolean, ipv6Enabled: Boolean): Boolean =
        (rootMode || vpnMode) && !ipv6Enabled

    fun queryStrategy(rootMode: Boolean, vpnMode: Boolean, ipv6Enabled: Boolean): String? =
        if (ipv4Only(rootMode, vpnMode, ipv6Enabled)) "UseIPv4" else null

    // Certificate-validated IP endpoints need no DNS bootstrap; remote DoH
    // still uses the proxy router, never local-mode/plaintext resolvers.
    fun encryptedResolvers(): List<String> =
        listOf("https://8.8.8.8/dns-query", "https://1.1.1.1/dns-query")

    // Local encrypted resolver for explicitly CN-direct DNS only. Pin its IPv4
    // hosts in the generated config and use a dedicated direct DNS routing tag.
    fun domesticEncryptedResolvers(): List<String> =
        listOf("https://dns.alidns.com/dns-query")

    fun proxyTargetStrategy(ipv4Only: Boolean): String? =
        if (ipv4Only) "ForceIPv4" else null

    // HEV transports both TCP and UDP (including intercepted DNS) through SOCKS.
    fun socksUdpEnabled(configured: Boolean, requiredByTunnel: Boolean): Boolean =
        configured || requiredByTunnel

    // Adding an IPv6 resolver to an IPv4-only VpnService implicitly enables that family.
    fun vpnDnsServers(configured: List<String>, ipv6Enabled: Boolean, fallbackIpv4: String): List<String> =
        configured.filter { ipv6Enabled || ':' !in it }.ifEmpty { listOf(fallbackIpv4) }

    // Root per-app routing shares Android's resolver cache with direct apps. A synthetic
    // address returned there cannot be decoded by an app whose packets bypass the core.
    fun fakeDnsEnabled(localDns: Boolean, fakeDns: Boolean, rootMode: Boolean, perApp: Boolean): Boolean =
        localDns && fakeDns && !(rootMode && perApp)
}

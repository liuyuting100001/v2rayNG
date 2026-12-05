package com.v2ray.ang.core

/** Address-family policy for generated device-tunnel DNS configurations. */
internal object ManagedDnsPolicy {
    fun queryStrategy(rootMode: Boolean, vpnMode: Boolean, ipv6Enabled: Boolean): String? =
        if ((rootMode || vpnMode) && !ipv6Enabled) "UseIPv4" else null

    // Root per-app routing shares Android's resolver cache with direct apps. A synthetic
    // address returned there cannot be decoded by an app whose packets bypass the core.
    fun fakeDnsEnabled(localDns: Boolean, fakeDns: Boolean, rootMode: Boolean, perApp: Boolean): Boolean =
        localDns && fakeDns && !(rootMode && perApp)
}

package com.v2ray.ang.core

/** Address-family policy for generated device-tunnel DNS configurations. */
internal object ManagedDnsPolicy {
    fun queryStrategy(rootMode: Boolean, vpnMode: Boolean, ipv6Enabled: Boolean): String? =
        if ((rootMode || vpnMode) && !ipv6Enabled) "UseIPv4" else null
}

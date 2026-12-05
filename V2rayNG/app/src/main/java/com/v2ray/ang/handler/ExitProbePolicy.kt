package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig

internal object ExitProbePolicy {
    fun endpoint(configuredUrl: String, ipv6Enabled: Boolean): String =
        if (!ipv6Enabled && configuredUrl == AppConfig.IP_API_URL) {
            "https://api-ipv4.ip.sb/geoip"
        } else {
            configuredUrl
        }
}

package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ExitProbePolicyTest {
    @Test
    fun ipv4OnlyUsesFamilySpecificDefault() {
        assertEquals("https://api-ipv4.ip.sb/geoip", ExitProbePolicy.endpoint(AppConfig.IP_API_URL, false))
    }

    @Test
    fun dualStackAndCustomProviderArePreserved() {
        assertEquals(AppConfig.IP_API_URL, ExitProbePolicy.endpoint(AppConfig.IP_API_URL, true))
        val custom = "https://example.com/ip"
        assertEquals(custom, ExitProbePolicy.endpoint(custom, false))
    }
}

package com.v2ray.ang.root

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RootCarrierScopeTest {
    @Test fun `carrier peer exception is restricted to system telephony owners and numeric peers`() {
        val ims = "NetworkAgentInfo{network{1} lp{{InterfaceName: rmnet_data2 PcscfAddresses: [ /2001:db8::1, /192.0.2.40, /example.org ] }} nc{[ Transports: CELLULAR Capabilities: IMS&MMTEL]}"
        val internet = "NetworkAgentInfo{network{2} lp{{InterfaceName: rmnet_data0 PcscfAddresses: [ /1.1.1.1 ] }} nc{[ Transports: CELLULAR Capabilities: INTERNET]}"
        val snapshot = RootCarrierScope.parse(listOf(ims, internet))
        assertEquals(listOf("rmnet_data2"), snapshot.interfaces)
        assertEquals(2, snapshot.peers.size)
        val script = RootCarrierScope.reconcile(RootCarrierScope.Snapshot(listOf("rmnet_data1"), emptyList()), snapshot)
        assertTrue(script.contains("carrier_remove ip6tables filter CORE6_FILTER -o rmnet_data1 -j RETURN"))
        assertTrue(script.contains("carrier_add iptables mangle CORE_FILTER -d 192.0.2.40 -m owner --uid-owner 1000 -j RETURN"))
        assertTrue(script.contains("carrier_add ip6tables filter CORE6_FILTER -d ${snapshot.peers.first { ':' in it }} -m owner --uid-owner 1001 -j RETURN"))
        assertFalse(script.contains("-d 1.1.1.1"))
        assertFalse(script.contains("example.org"))
        assertFalse(script.contains("-F "))
        assertFalse(script.contains("-N "))
        assertTrue(RootCarrierScope.parse(listOf(ims, internet.replace("rmnet_data0", "rmnet_data2"))).peers.isEmpty())
    }
}

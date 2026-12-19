package io.github.mangi.eta.agent.device.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WirelessEndpointTest {
    @Test fun pairingCodeKeepsLeadingZeroesAndRejectsNonDigits() {
        assertEquals("003901", pairingCode(" 003901\n"))
        listOf(null, "", "12345", "1234567", "00a100", "12 345", "１２３４５６").forEach {
            assertNull(pairingCode(it))
        }
    }

    @Test fun acceptsLocalIpv4AndIpv6ConnectionAddresses() {
        assertEquals(WirelessEndpoint("127.0.0.1", 37123), WirelessEndpoint.parse("127.0.0.1:37123"))
        assertEquals(WirelessEndpoint("::1", 37123), WirelessEndpoint.parse("[::1]:37123"))
    }

    @Test fun rejectsMissingPortsRemoteHostsAndUrlComponents() {
        listOf("127.0.0.1", "127.0.0.1:0", "127.0.0.1:65536", "127.0.0.1:123/path",
            "user@127.0.0.1:123", "127.0.0.1:123?x=1", "127.0.0.1:123#x",
            "example.org:5555", "192.0.2.1:5555").forEach { assertNull(it, WirelessEndpoint.parse(it)) }
    }
}

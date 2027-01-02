package com.captiveguard.vpn

import com.captiveguard.vpn.data.NetworkSnapshot
import com.captiveguard.vpn.data.TransportType
import com.captiveguard.vpn.vpn.PhysicalNetworkCandidate
import com.captiveguard.vpn.vpn.PhysicalNetworkSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkProbeSelectorTest {

    @Test
    fun networkSnapshotSignatureIncludesValidationState() {
        val validated = NetworkSnapshot(
            networkId = "100",
            ssid = "CorpWifi",
            transport = TransportType.WIFI,
            defaultGatewayIpv4 = "192.168.1.1",
            isValidated = true
        )
        val unvalidated = validated.copy(isValidated = false)

        assertEquals(validated.baseSignature, unvalidated.baseSignature)
        assertNotEquals(validated.signature, unvalidated.signature)
    }

    @Test
    fun validatedWifiBeatsValidatedCellular() {
        val wifi = PhysicalNetworkCandidate("wifi", TransportType.WIFI, isValidated = true, hasCaptivePortal = false)
        val cellular = PhysicalNetworkCandidate("cell", TransportType.CELLULAR, isValidated = true, hasCaptivePortal = false)

        assertEquals("wifi", PhysicalNetworkSelector.selectBest(listOf(cellular, wifi))?.handle)
    }

    @Test
    fun validatedCellularBeatsUnvalidatedWifi() {
        val wifi = PhysicalNetworkCandidate("wifi", TransportType.WIFI, isValidated = false, hasCaptivePortal = false)
        val cellular = PhysicalNetworkCandidate("cell", TransportType.CELLULAR, isValidated = true, hasCaptivePortal = false)

        assertEquals("cell", PhysicalNetworkSelector.selectBest(listOf(wifi, cellular))?.handle)
    }

    @Test
    fun validatedEthernetBeatsUnvalidatedWifi() {
        val wifi = PhysicalNetworkCandidate("wifi", TransportType.WIFI, isValidated = false, hasCaptivePortal = false)
        val ethernet = PhysicalNetworkCandidate("eth", TransportType.ETHERNET, isValidated = true, hasCaptivePortal = false)

        assertEquals("eth", PhysicalNetworkSelector.selectBest(listOf(wifi, ethernet))?.handle)
    }

    @Test
    fun validatedCellularBeatsUnvalidatedCaptivePortalWifi() {
        val wifiPortal = PhysicalNetworkCandidate("wifi-portal", TransportType.WIFI, isValidated = false, hasCaptivePortal = true)
        val cellular = PhysicalNetworkCandidate("cell", TransportType.CELLULAR, isValidated = true, hasCaptivePortal = false)

        assertEquals("cell", PhysicalNetworkSelector.selectBest(listOf(wifiPortal, cellular))?.handle)
    }

    @Test
    fun unvalidatedWifiSelectedWhenNoValidatedNetworkExists() {
        val wifi = PhysicalNetworkCandidate("wifi", TransportType.WIFI, isValidated = false, hasCaptivePortal = false)

        assertEquals("wifi", PhysicalNetworkSelector.selectBest(listOf(wifi))?.handle)
    }

    @Test
    fun unvalidatedWifiBeatsUnvalidatedCellular() {
        val wifi = PhysicalNetworkCandidate("wifi", TransportType.WIFI, isValidated = false, hasCaptivePortal = false)
        val cellular = PhysicalNetworkCandidate("cell", TransportType.CELLULAR, isValidated = false, hasCaptivePortal = false)

        assertEquals("wifi", PhysicalNetworkSelector.selectBest(listOf(cellular, wifi))?.handle)
    }

    @Test
    fun emptyCandidateListReturnsNull() {
        assertNull(PhysicalNetworkSelector.selectBest<String>(emptyList()))
    }
}

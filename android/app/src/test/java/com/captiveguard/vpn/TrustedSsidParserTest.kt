package com.captiveguard.vpn

import com.captiveguard.vpn.data.TrustedSsidParser
import org.junit.Assert.assertEquals
import org.junit.Test

class TrustedSsidParserTest {

    @Test
    fun parsesCommentsBlankLinesAndCrlf() {
        val raw = "# Comment line\r\n  \r\nOffice-WiFi\r\n   # indented comment\nHome Network  \r\n\n"
        val parsed = TrustedSsidParser.parseList(raw)
        assertEquals(setOf("Office-WiFi", "Home Network"), parsed)
    }

    @Test
    fun normalizesQuotedAndUnknownAndroidSsids() {
        assertEquals("Office-WiFi", TrustedSsidParser.normalizeSsid("\"Office-WiFi\""))
        assertEquals("Home", TrustedSsidParser.normalizeSsid(" Home "))
        assertEquals("", TrustedSsidParser.normalizeSsid("<unknown ssid>"))
        assertEquals("", TrustedSsidParser.normalizeSsid("\"<unknown ssid>\""))
        assertEquals("", TrustedSsidParser.normalizeSsid(null))
        assertEquals("", TrustedSsidParser.normalizeSsid("   "))
    }
}

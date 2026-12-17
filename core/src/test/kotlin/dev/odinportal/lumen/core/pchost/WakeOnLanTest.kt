package dev.odinportal.lumen.core.pchost

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** LumenDo: the Wake-on-LAN packet and the MAC address the player types (user, 2026-12-17). */
class WakeOnLanTest {
    @Test
    fun theUsualWaysOfWritingAMacAreRead() {
        assertEquals("AA:BB:CC:DD:EE:0F", WakeOnLan.normalize("aa:bb:cc:dd:ee:0f"))
        assertEquals("AA:BB:CC:DD:EE:0F", WakeOnLan.normalize(" AA-BB-CC-DD-EE-0F "))
        assertEquals("AA:BB:CC:DD:EE:0F", WakeOnLan.normalize("aabbccddee0f"))
        assertNull(WakeOnLan.normalize("aa:bb-cc:dd:ee:0f"))
        assertNull(WakeOnLan.normalize("aa:bb:cc:dd:ee"))
        assertNull(WakeOnLan.normalize("gg:bb:cc:dd:ee:0f"))
        // Sunshine's placeholder for clients that aren't paired
        assertNull(WakeOnLan.normalize("00:00:00:00:00:00"))
    }

    @Test
    fun thePacketIsSixFfsThenTheMacSixteenTimes() {
        val packet = WakeOnLan.packet("01:02:03:04:05:06")
        assertEquals(102, packet.size)
        assertArrayEquals(ByteArray(6) { 0xFF.toByte() }, packet.copyOfRange(0, 6))
        for (i in 0 until 16) assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), packet.copyOfRange(6 + i * 6, 12 + i * 6))
    }
}

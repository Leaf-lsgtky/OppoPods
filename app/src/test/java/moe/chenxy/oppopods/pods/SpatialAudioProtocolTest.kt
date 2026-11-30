package moe.chenxy.oppopods.pods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialAudioProtocolTest {
    @Test
    fun `handshake capability bit selects the headset spatial type protocol`() {
        val capabilityBytes = ByteArray(6).also { it[5] = 0x80.toByte() }
        val response = packet(Cmd.HANDSHAKE_RESPONSE, byteArrayOf(0) + capabilityBytes)

        assertTrue(RemoteCapabilityParser.supportsHeadsetSpatialType(response) == true)
        assertFalse(RemoteCapabilityParser.supportsHeadsetSpatialType(
            packet(Cmd.HANDSHAKE_RESPONSE, byteArrayOf(0) + ByteArray(6))
        ) == true)
        assertFalse(RemoteCapabilityParser.supportsHeadsetSpatialType(
            packet(Cmd.HANDSHAKE_RESPONSE, byteArrayOf(1) + capabilityBytes)
        ) == true)
        assertNull(RemoteCapabilityParser.supportsHeadsetSpatialType(packet(Cmd.QUERY_STATUS, byteArrayOf())))
    }

    @Test
    fun `headset spatial type response reads mode after success status`() {
        val response = packet(Cmd.HEADSET_SPATIAL_TYPE_RESPONSE, byteArrayOf(0, SpatialAudioMode.HEAD_TRACKING.toByte()))

        assertEquals(SpatialAudioMode.HEAD_TRACKING, SpatialAudioParser.parseModeResponse(response))
        assertNull(SpatialAudioParser.parseModeResponse(
            packet(Cmd.HEADSET_SPATIAL_TYPE_RESPONSE, byteArrayOf(1, SpatialAudioMode.FIXED.toByte()))
        ))
        assertNull(SpatialAudioParser.parseModeResponse(
            packet(Cmd.HEADSET_SPATIAL_TYPE_RESPONSE, byteArrayOf(0, 3))
        ))
    }

    @Test
    fun `new and legacy spatial control packets preserve their distinct wire formats`() {
        val query = OppoPackets.buildQueryHeadsetSpatialType()
        val newMode = OppoPackets.buildSetSpatialAudioMode(SpatialAudioMode.FIXED)
        val legacySwitch = OppoPackets.buildSetSpatialSound(true)

        assertEquals(Cmd.QUERY_HEADSET_SPATIAL_TYPE, command(query))
        assertEquals(Cmd.SET_SPATIAL_AUDIO, command(newMode))
        assertEquals(listOf(SpatialAudioMode.FIXED), payload(newMode))
        assertEquals(Cmd.SET_GAME_MODE, command(legacySwitch))
        assertEquals(listOf(BatchParamId.SPATIAL_SOUND, 1), payload(legacySwitch))
    }

    private fun packet(command: Int, payload: ByteArray): ByteArray {
        val packetLength = 7 + payload.size
        return byteArrayOf(
            0xAA.toByte(), packetLength.toByte(), 0, 0,
            command.toByte(), (command ushr 8).toByte(), 0xF0.toByte(),
            payload.size.toByte(), 0,
        ) + payload
    }

    private fun command(packet: ByteArray): Int =
        (packet[4].toInt() and 0xFF) or ((packet[5].toInt() and 0xFF) shl 8)

    private fun payload(packet: ByteArray): List<Int> {
        val size = (packet[7].toInt() and 0xFF) or ((packet[8].toInt() and 0xFF) shl 8)
        return (0 until size).map { packet[9 + it].toInt() and 0xFF }
    }
}

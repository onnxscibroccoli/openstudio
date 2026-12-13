package dev.openstudio.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class PcmWaveTest {
    private fun wav(rate: Int = 24000): ByteArray {
        val b = ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(44).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(8)
        listOf(100, 200, 300, 400).forEach { b.putShort(it.toShort()) }
        return b.array()
    }
    @Test fun usesActualRate() {
        val parsed = PcmWave.decode(wav())
        assertEquals(24000, parsed.rate)
        assertArrayEquals(shortArrayOf(100, 200, 300, 400), parsed.samples)
        assertEquals(1, parsed.resample(8000).size)
    }
    @Test fun rejectsMalformedLengthsAndUnsupportedPcm() {
        assertTrue(runCatching { PcmWave.decode(wav().copyOf(50)) }.isFailure)
        val bad = wav(); bad[34] = 8
        assertTrue(runCatching { PcmWave.decode(bad) }.isFailure)
        assertTrue(runCatching { PcmWave.decode(ByteArray(44)) }.isFailure)
    }
    @Test fun skipsOddPaddedChunks() {
        val bytes = wav()
        val chunk = byteArrayOf(74, 85, 78, 75, 1, 0, 0, 0, 42, 0)
        val combined = bytes.copyOfRange(0, 12) + chunk + bytes.copyOfRange(12, bytes.size)
        assertEquals(24000, PcmWave.decode(combined).rate)
    }
}

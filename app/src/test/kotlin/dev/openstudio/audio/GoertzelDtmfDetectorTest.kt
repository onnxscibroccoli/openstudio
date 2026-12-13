package dev.openstudio.audio

import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class GoertzelDtmfDetectorTest {
    @Test
    fun detectsKeypadDigits() {
        val digits = "123A456B789C*0#D"
        val rows = doubleArrayOf(697.0, 770.0, 852.0, 941.0)
        val cols = doubleArrayOf(1209.0, 1336.0, 1477.0, 1633.0)
        val map = arrayOf(
            charArrayOf('1', '2', '3', 'A'),
            charArrayOf('4', '5', '6', 'B'),
            charArrayOf('7', '8', '9', 'C'),
            charArrayOf('*', '0', '#', 'D'),
        )
        for (digit in digits) {
            var row = 0
            var col = 0
            for (r in map.indices) {
                val c = map[r].indexOf(digit)
                if (c >= 0) {
                    row = r
                    col = c
                }
            }
            val frame = ShortArray(KotlinGoertzel.FRAME) { i ->
                val t = i / 8000.0
                val sample = 0.5 * sin(2.0 * Math.PI * rows[row] * t) + 0.5 * sin(2.0 * Math.PI * cols[col] * t)
                (sample * 16000.0).toInt().toShort()
            }
            assertEquals(digit.code, KotlinGoertzel.detectFrame(frame, 8000))
        }
    }

    @Test fun rejectsSilenceNoiseAndSingleTone() {
        val random = java.util.Random(27)
        repeat(100) {
            val noise = ShortArray(205) { (random.nextInt(16001) - 8000).toShort() }
            assertEquals(0, KotlinGoertzel.detectFrame(noise, 8000))
        }
        assertEquals(0, KotlinGoertzel.detectFrame(ShortArray(205), 8000))
        val tone = ShortArray(205) { (8000 * sin(2 * Math.PI * 697 * it / 8000)).toInt().toShort() }
        assertEquals(0, KotlinGoertzel.detectFrame(tone, 8000))
        val quiet = ShortArray(205) { ((sin(2 * Math.PI * 697 * it / 8000) + sin(2 * Math.PI * 1209 * it / 8000)) * 8).toInt().toShort() }
        assertEquals(0, KotlinGoertzel.detectFrame(quiet, 8000))
    }
}

package dev.openstudio.audio

class GoertzelDtmfDetector(sampleRate: Int = 8000) : AutoCloseable {
    private val nativeHandle = NativeDtmf.tryCreate(sampleRate)
    private val fallback = if (nativeHandle == 0L) KotlinGoertzel(sampleRate) else null

    fun push(pcm: ShortArray): Char? {
        if (pcm.isEmpty()) return null
        val code = if (nativeHandle != 0L) {
            NativeDtmf.process(nativeHandle, pcm)
        } else {
            fallback?.push(pcm) ?: 0
        }
        return if (code == 0) null else code.toChar()
    }

    override fun close() {
        if (nativeHandle != 0L) NativeDtmf.destroy(nativeHandle)
    }
}

class KotlinGoertzel(private val sampleRate: Int) {
    private val pending = ArrayList<Int>(512)
    private var lastDigit = 0
    private var repeat = 0
    private var gap = 0

    fun push(pcm: ShortArray): Int {
        for (sample in pcm) pending.add(sample.toInt())
        var found = 0
        while (pending.size >= FRAME) {
            val frame = ShortArray(FRAME) { pending[it].toShort() }
            repeat(FRAME) { pending.removeAt(0) }
            val digit = detectFrame(frame, sampleRate)
            if (digit == 0) {
                gap += 1
                if (gap > 2) {
                    lastDigit = 0
                    repeat = 0
                }
                continue
            }
            gap = 0
            if (digit == lastDigit) repeat += 1 else {
                lastDigit = digit
                repeat = 1
            }
            if (repeat == 2) found = digit
        }
        return found
    }

    companion object {
        const val FRAME = 205
        private val rows = doubleArrayOf(697.0, 770.0, 852.0, 941.0)
        private val cols = doubleArrayOf(1209.0, 1336.0, 1477.0, 1633.0)
        private val map = arrayOf(
            charArrayOf('1', '2', '3', 'A'),
            charArrayOf('4', '5', '6', 'B'),
            charArrayOf('7', '8', '9', 'C'),
            charArrayOf('*', '0', '#', 'D'),
        )

        fun detectFrame(frame: ShortArray, sampleRate: Int): Int {
            val energy = frame.sumOf { val sample = it.toDouble() / 32768.0; sample * sample }
            if (energy < frame.size * 0.00001) return 0
            val rowP = DoubleArray(4)
            val colP = DoubleArray(4)
            var rowSum = 0.0
            var colSum = 0.0
            var ri = 0
            var ci = 0
            for (i in 0 until 4) {
                rowP[i] = binPower(frame, rows[i], sampleRate)
                colP[i] = binPower(frame, cols[i], sampleRate)
                rowSum += rowP[i]
                colSum += colP[i]
                if (rowP[i] > rowP[ri]) ri = i
                if (colP[i] > colP[ci]) ci = i
            }
            var secondRow = 0.0
            var secondCol = 0.0
            for (i in 0 until 4) {
                if (i != ri) secondRow = maxOf(secondRow, rowP[i])
                if (i != ci) secondCol = maxOf(secondCol, colP[i])
            }
            val total = rowSum + colSum
            if (total <= 0.0 || rowP[ri] + colP[ci] < energy * frame.size * 0.35) return 0
            if (rowP[ri] < total * 0.15 || colP[ci] < total * 0.15) return 0
            if (rowP[ri] < secondRow * 4.0 || colP[ci] < secondCol * 4.0) return 0
            val twist = kotlin.math.abs(10.0 * kotlin.math.log10(rowP[ri] / colP[ci]))
            if (twist > 8.0) return 0
            return map[ri][ci].code
        }

        private fun binPower(frame: ShortArray, freq: Double, sampleRate: Int): Double {
            val coeff = 2.0 * kotlin.math.cos(2.0 * Math.PI * freq / sampleRate)
            var s0 = 0.0
            var s1 = 0.0
            var s2 = 0.0
            for (sample in frame) {
                val x = sample / 32768.0
                s0 = x + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            return s1 * s1 + s2 * s2 - coeff * s1 * s2
        }
    }
}

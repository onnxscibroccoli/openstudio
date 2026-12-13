package dev.openstudio.audio

/** Bounded PCM16 WAV parser, including padded RIFF chunks and actual TTS sample rate. */
data class PcmWave(val samples: ShortArray, val rate: Int) {
    companion object {
        fun decode(bytes: ByteArray): PcmWave {
            require(bytes.size in 44..16_000_000)
            fun text(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
            fun u16(at: Int) = (bytes[at].toInt() and 255) or ((bytes[at + 1].toInt() and 255) shl 8)
            fun u32(at: Int): Long = (0..3).sumOf { (bytes[at + it].toLong() and 255) shl (8 * it) }
            require(text(0) == "RIFF" && text(8) == "WAVE")
            var rate = 0
            var channels = 0
            var data: ByteArray? = null
            var at = 12
            while (at + 8 <= bytes.size) {
                val length = u32(at + 4)
                require(length <= bytes.size - at - 8)
                val start = at + 8
                when (text(at)) {
                    "fmt " -> {
                        require(length >= 16 && u16(start) == 1 && u16(start + 14) == 16)
                        channels = u16(start + 2)
                        rate = u32(start + 4).toInt()
                        require(channels in 1..2 && rate in 8000..96000)
                    }
                    "data" -> data = bytes.copyOfRange(start, start + length.toInt())
                }
                at = start + length.toInt() + (length.toInt() and 1)
            }
            require(rate > 0 && data != null && data.isNotEmpty() && data.size % (channels * 2) == 0)
            val raw = data.toShorts()
            val mono = if (channels == 1) raw else ShortArray(raw.size / 2) { ((raw[it * 2].toInt() + raw[it * 2 + 1]) / 2).toShort() }
            return PcmWave(mono, rate)
        }
    }
    fun resample(to: Int): ShortArray {
        require(to in 8000..96000)
        if (to == rate) return samples
        return ShortArray((samples.size.toLong() * to / rate).toInt()) { i ->
            val position = i.toDouble() * rate / to
            val left = position.toInt().coerceAtMost(samples.lastIndex)
            val right = (left + 1).coerceAtMost(samples.lastIndex)
            (samples[left] + (samples[right] - samples[left]) * (position - left)).toInt().toShort()
        }
    }
}

package dev.openstudio.ai

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.openstudio.audio.AudioTransport
import dev.openstudio.audio.toPcmBytes
import dev.openstudio.audio.toShorts
import dev.openstudio.flow.Rules
import dev.openstudio.pbx.PbxBridge
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class VoiceAgentSession(
    private val context: Context,
    private val transport: AudioTransport,
    private val cellularId: Int,
) {
    private val llm = LlmApiClient()

    suspend fun speak(text: String) {
        if (text.isBlank()) return
        val pcm = synthesize(context, text)
        if (pcm.isEmpty()) return
        val rated = resample(pcm, 22050, transport.sampleRate)
        var offset = 0
        while (offset < rated.size) {
            val n = minOf(320, rated.size - offset)
            val slice = rated.copyOfRange(offset, offset + n)
            transport.writeUplinkPcm(slice.toPcmBytes())
            if (cellularId > 0 && PbxBridge.loaded) PbxBridge.nativeInjectUplink(cellularId, slice)
            offset += n
            delay(15)
        }
    }

    suspend fun converse(rules: Rules, persona: String, systemPrompt: String, passPhrases: List<String>, log: MutableList<String>): String {
        val greeting = greeting(systemPrompt, persona)
        log += "agent: $greeting"
        speak(greeting)
        var cloudMiss = false
        repeat(4) { turn ->
            val heard = listen()
            if (heard == null) return "hangup"
            log += "caller: $heard"
            val local = guard(heard, persona, passPhrases) ?: localTurn(heard, persona, turn)
            val decision = if (local.forced) {
                local
            } else {
                val cloud = cloudTurn(rules, systemPrompt, log)
                if (cloud == null && rules.llmBaseUrl.isNotBlank() && !cloudMiss) {
                    cloudMiss = true
                    log += "system: Cloud model did not answer. On-device policy continued."
                }
                cloud ?: local
            }
            log += "agent: ${decision.say}"
            speak(decision.say)
            if (decision.action != "continue") return decision.action
        }
        speak("I have to clear the line.")
        return "hangup"
    }

    private suspend fun listen(): String? {
        val buf = ByteArray(640)
        val captured = ArrayList<Short>(16000)
        val deadline = System.currentTimeMillis() + 9000
        var voiced = false
        while (System.currentTimeMillis() < deadline && captured.size < 16000 * 4) {
            val n = transport.readDownlinkPcm(buf)
            if (n > 1) {
                val shorts = buf.toShorts(n - (n % 2))
                if (cellularId > 0 && PbxBridge.loaded) PbxBridge.nativePushDownlink(cellularId, shorts)
                shorts.forEach { captured += it.toInt().toShort() }
                val energy = shorts.maxOf { kotlin.math.abs(it.toInt()) }
                if (energy > 1200) voiced = true
                if (voiced && energy < 400 && captured.size > 4000) break
            } else {
                delay(20)
            }
        }
        if (!voiced) return ""
        if (rulesSttBlank()) return "(speech)"
        return transcribe(captured.toShortArray()) ?: "(speech)"
    }

    private fun rulesSttBlank(): Boolean {
        val rules = dev.openstudio.flow.StudioRepository.rules()
        return rules.sttUrl.isBlank() || rules.sttKey.isBlank()
    }

    private fun transcribe(pcm: ShortArray): String? {
        val rules = dev.openstudio.flow.StudioRepository.rules()
        val wav = pcmToWav(pcm, transport.sampleRate)
        val body = wav.toRequestBody("audio/wav".toMediaType())
        val request = okhttp3.Request.Builder()
            .url(rules.sttUrl)
            .header("Authorization", "Bearer ${rules.sttKey}")
            .post(body)
            .build()
        return try {
            okhttp3.OkHttpClient().newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val raw = response.body?.string().orEmpty()
                org.json.JSONObject(raw).optString("text").ifBlank { null }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun cloudTurn(rules: Rules, systemPrompt: String, log: List<String>): Decision? {
        val history = log.mapNotNull { line ->
            when {
                line.startsWith("caller: ") -> "user" to line.removePrefix("caller: ")
                line.startsWith("agent: ") -> "assistant" to line.removePrefix("agent: ")
                else -> null
            }
        }
        val system = systemPrompt + "\nReply with only JSON {\"say\": string, \"action\": \"continue\"|\"transfer\"|\"hangup\"}."
        val text = withContext(Dispatchers.IO) {
            llm.stream(rules.llmBaseUrl, rules.llmKey, rules.llmModel, system, history) {}
        } ?: return null
        val match = Regex("\\{[\\s\\S]*\\}").find(text)?.value ?: return null
        val json = runCatching { org.json.JSONObject(match) }.getOrNull() ?: return null
        val say = json.optString("say")
        if (say.isBlank()) return null
        val action = json.optString("action")
        return Decision(say.take(420), if (action == "transfer" || action == "hangup") action else "continue", false)
    }

    private data class Decision(val say: String, val action: String, val forced: Boolean)

    private fun guard(text: String, persona: String, phrases: List<String>): Decision? {
        val hay = text.lowercase()
        if (phrases.any { it.length > 1 && hay.contains(it.lowercase()) }) {
            return Decision("Pass phrase accepted. Ringing this phone.", "transfer", true)
        }
        if (persona != "waster" && SCAM.containsMatchIn(text)) {
            return Decision("This line does not take payment, warrant, or warranty calls.", "hangup", true)
        }
        return null
    }

    private fun localTurn(text: String, persona: String, turn: Int): Decision {
        if (persona == "waster") {
            val lines = listOf(
                "Spell the company name with the phonetic alphabet.",
                "Read the last four of the account, then the billing city.",
                "That queue is closed. Call back in writing.",
            )
            val say = lines[turn.coerceAtMost(lines.lastIndex)]
            return Decision(say, if (turn >= lines.lastIndex) "hangup" else "continue", false)
        }
        if (Regex("school|doctor|pharmacy|neighbor|pickup|delivery|landlord|clinic", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            return Decision("That sounds like a real errand. I'll ring through.", "transfer", false)
        }
        if (turn == 0) return Decision("Who is calling, and what is this about?", "continue", false)
        return Decision("I can't verify this. The line is closing.", "hangup", false)
    }

    private fun greeting(prompt: String, persona: String): String {
        val match = Regex("(?m)^Greeting:\\s*(.+)$").find(prompt)
        if (match != null) return match.groupValues[1].trim()
        return if (persona == "waster") {
            "State the account number slowly, including the city on the bill."
        } else {
            "Say your name and why you are calling."
        }
    }

    companion object {
        private val SCAM = Regex("warranty|social security|\\birs\\b|gift card|student loan|medicare|virus on your", RegexOption.IGNORE_CASE)

        private suspend fun synthesize(context: Context, text: String): ShortArray = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                var resumed = false
                fun finish(pcm: ShortArray) {
                    if (resumed) return
                    resumed = true
                    if (cont.isActive) cont.resume(pcm)
                }
                val holder = arrayOfNulls<TextToSpeech>(1)
                val created = TextToSpeech(context.applicationContext) { status ->
                    val tts = holder[0]
                    if (tts == null || status != TextToSpeech.SUCCESS) {
                        tts?.shutdown()
                        finish(ShortArray(0))
                        return@TextToSpeech
                    }
                    tts.language = Locale.US
                    val file = File(context.cacheDir, "openstudio-tts.wav")
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            val pcm = readWav(file)
                            file.delete()
                            tts.shutdown()
                            finish(pcm)
                        }
                        override fun onError(utteranceId: String?) {
                            tts.shutdown()
                            finish(ShortArray(0))
                        }
                    })
                    if (tts.synthesizeToFile(text, Bundle(), file, "openstudio") == TextToSpeech.ERROR) {
                        tts.shutdown()
                        finish(ShortArray(0))
                    }
                }
                holder[0] = created
                cont.invokeOnCancellation { holder[0]?.shutdown() }
            }
        }

        private fun readWav(file: File): ShortArray {
            if (!file.exists()) return ShortArray(0)
            val bytes = file.readBytes()
            if (bytes.size < 44) return ShortArray(0)
            var offset = 12
            var dataAt = -1
            var dataLen = 0
            while (offset + 8 <= bytes.size) {
                val id = String(bytes, offset, 4)
                val size = (bytes[offset + 4].toInt() and 0xff) or
                    ((bytes[offset + 5].toInt() and 0xff) shl 8) or
                    ((bytes[offset + 6].toInt() and 0xff) shl 16) or
                    ((bytes[offset + 7].toInt() and 0xff) shl 24)
                if (id == "data") {
                    dataAt = offset + 8
                    dataLen = size
                    break
                }
                offset += 8 + size
            }
            if (dataAt < 0) return ShortArray(0)
            val end = minOf(bytes.size, dataAt + dataLen)
            val samples = ShortArray((end - dataAt) / 2)
            var i = 0
            var p = dataAt
            while (p + 1 < end && i < samples.size) {
                val lo = bytes[p].toInt() and 0xff
                val hi = bytes[p + 1].toInt()
                samples[i] = ((hi shl 8) or lo).toShort()
                i += 1
                p += 2
            }
            return samples
        }

        private fun resample(pcm: ShortArray, from: Int, to: Int): ShortArray {
            if (from == to || pcm.isEmpty()) return pcm
            val outLen = (pcm.size.toLong() * to / from).toInt().coerceAtLeast(1)
            return ShortArray(outLen) { index ->
                val src = index.toDouble() * from / to
                val i0 = src.toInt().coerceIn(0, pcm.lastIndex)
                val i1 = (i0 + 1).coerceAtMost(pcm.lastIndex)
                val frac = (src - i0).toFloat()
                (pcm[i0] * (1f - frac) + pcm[i1] * frac).toInt().toShort()
            }
        }

        private fun pcmToWav(pcm: ShortArray, sampleRate: Int): ByteArray {
            val data = ByteArray(pcm.size * 2)
            for (i in pcm.indices) {
                data[i * 2] = (pcm[i].toInt() and 0xff).toByte()
                data[i * 2 + 1] = ((pcm[i].toInt() shr 8) and 0xff).toByte()
            }
            val header = ByteArray(44)
            fun s(o: Int, t: String) { t.forEachIndexed { i, c -> header[o + i] = c.code.toByte() } }
            fun u32(o: Int, v: Int) {
                header[o] = (v and 0xff).toByte()
                header[o + 1] = ((v shr 8) and 0xff).toByte()
                header[o + 2] = ((v shr 16) and 0xff).toByte()
                header[o + 3] = ((v shr 24) and 0xff).toByte()
            }
            fun u16(o: Int, v: Int) {
                header[o] = (v and 0xff).toByte()
                header[o + 1] = ((v shr 8) and 0xff).toByte()
            }
            s(0, "RIFF"); u32(4, 36 + data.size); s(8, "WAVE"); s(12, "fmt ")
            u32(16, 16); u16(20, 1); u16(22, 1); u32(24, sampleRate); u32(28, sampleRate * 2)
            u16(32, 2); u16(34, 16); s(36, "data"); u32(40, data.size)
            return header + data
        }
    }
}

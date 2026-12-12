package dev.openstudio.flow

import android.content.Context
import dev.openstudio.ai.VoiceAgentSession
import dev.openstudio.audio.AudioTransport
import dev.openstudio.audio.AudioTransportFactory
import dev.openstudio.audio.GoertzelDtmfDetector
import dev.openstudio.audio.toPcmBytes
import dev.openstudio.audio.toShorts
import dev.openstudio.ledger.CallLedgerDatabase
import dev.openstudio.ledger.CallRecord
import dev.openstudio.ledger.WavWriter
import dev.openstudio.ledger.sha256Hex
import dev.openstudio.pbx.PbxBridge
import dev.openstudio.telecom.CallDirector
import java.io.File
import java.util.UUID
import kotlinx.coroutines.delay

object FlowExecutionEngine {
    suspend fun run(context: Context) {
        val live = CallDirector.live.value ?: return
        val graph = StudioRepository.graph()
        val rules = StudioRepository.rules()
        if (PbxBridge.boundPort <= 0) PbxBridge.start(5060)
        val cellular = if (PbxBridge.loaded) PbxBridge.nativeOpenCellular(live.number) else -1
        val transport = AudioTransportFactory.open(context, rules.mode(), 8000)
        val dtmf = GoertzelDtmfDetector(transport.sampleRate)
        val voice = VoiceAgentSession(context, transport, cellular)
        val transcript = mutableListOf<String>()
        val path = mutableListOf<String>()
        val started = System.currentTimeMillis()
        val dir = File(context.filesDir, "ledger").apply { mkdirs() }
        val wavFile = File(dir, "$started.wav")
        val wav = WavWriter(wavFile, transport.sampleRate)
        var disposition = "hangup"
        try {
            var node = graph.nodes.find { it.id == graph.entryId }
            var steps = 0
            val visits = HashMap<String, Int>()
            while (node != null && steps < 24 && CallDirector.phase.value != "idle") {
                steps += 1
                val seen = (visits[node.id] ?: 0) + 1
                visits[node.id] = seen
                if (seen > 4) {
                    disposition = "hangup"
                    break
                }
                path += node.title
                val port = step(node, graph, live.number, live.name, live.stir, rules, transport, dtmf, voice, wav, cellular, transcript)
                when (port) {
                    "__passed" -> { disposition = "passed"; break }
                    "__voicemail" -> { disposition = "voicemail"; break }
                    "__rejected" -> { disposition = "rejected"; break }
                    "__hangup" -> { disposition = "hangup"; break }
                }
                val edge = graph.edges.find { it.from == node.id && it.fromPort == port }
                    ?: graph.edges.find { it.from == node.id && it.fromPort == "other" }
                node = edge?.let { link -> graph.nodes.find { it.id == link.to } }
                if (edge == null) disposition = "hangup"
            }
        } finally {
            wav.finish(wavFile)
            dtmf.close()
            transport.stopStream()
            if (cellular > 0 && PbxBridge.loaded) PbxBridge.nativeHangup(cellular)
        }
        val bytes = if (wavFile.exists()) wavFile.readBytes() else ByteArray(0)
        val record = CallRecord(
            id = UUID.randomUUID().toString(),
            number = live.number,
            displayName = live.name,
            startedAt = started,
            durationMs = System.currentTimeMillis() - started,
            stir = live.stir,
            disposition = disposition,
            sha256 = sha256Hex(bytes),
            wavPath = wavFile.absolutePath,
            transcript = transcript.joinToString("\n"),
            nodePath = path.joinToString(" > "),
        )
        CallLedgerDatabase.get(context).calls().upsert(record)
    }

    private suspend fun step(
        node: FlowNode,
        graph: FlowGraph,
        number: String,
        name: String?,
        stir: String,
        rules: Rules,
        transport: AudioTransport,
        dtmf: GoertzelDtmfDetector,
        voice: VoiceAgentSession,
        wav: WavWriter,
        cellular: Int,
        transcript: MutableList<String>,
    ): String {
        return when (node.kind) {
            NodeKind.INBOUND -> "next"
            NodeKind.STIR -> if (stir == "A") "A" else if (stir == "C") "C" else "B"
            NodeKind.CONTACT -> if (name != null) "known" else "unknown"
            NodeKind.AREA -> {
                val allow = (rules.allowNpas + node.config.allowNpas).toSet()
                val block = (rules.blockNpas + node.config.blockNpas).toSet()
                val npa = npaOf(number)
                if (npa == null || npa in block || npa !in allow) "block" else "allow"
            }
            NodeKind.REGEX -> {
                val source = node.config.regex
                if (source.isBlank()) "miss" else {
                    val hit = runCatching {
                        val re = Regex(source, RegexOption.IGNORE_CASE)
                        re.containsMatchIn(number) || (name != null && re.containsMatchIn(name))
                    }.getOrDefault(false)
                    val matched = if (node.config.invertRegex) !hit else hit
                    if (matched) "match" else "miss"
                }
            }
            NodeKind.TIME -> {
                val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                val open = if (node.config.startHour <= node.config.endHour) {
                    hour >= node.config.startHour && hour < node.config.endHour
                } else {
                    hour >= node.config.startHour || hour < node.config.endHour
                }
                if (open) "open" else "closed"
            }
            NodeKind.DISCLOSURE -> {
                val text = node.config.disclosure.ifBlank { rules.disclosure }
                transcript += "system: $text"
                voice.speak(text)
                "next"
            }
            NodeKind.IVR -> {
                val prompt = node.config.prompt
                transcript += "system: $prompt"
                voice.speak(prompt)
                val digit = awaitDigit(transport, dtmf, wav, cellular, node.config.timeoutMs)
                if (digit == null) "__hangup" else {
                    transcript += "caller: $digit"
                    val wired = graph.edges.any { it.from == node.id && it.fromPort == digit.toString() }
                    if (wired || digit == '1' || digit == '2') digit.toString() else "other"
                }
            }
            NodeKind.AGENT -> {
                val prompt = node.config.systemPrompt.ifBlank { rules.systemPrompt }
                val persona = if (node.config.systemPrompt.isNotBlank()) node.config.persona else rules.persona
                val phrases = (rules.passPhrases + node.config.passPhrases).filter { it.isNotBlank() }
                voice.converse(rules, persona, prompt, phrases, transcript)
            }
            NodeKind.HUMAN -> connectHuman(node, rules, transport, wav, cellular, transcript)
            NodeKind.VOICEMAIL -> {
                val prompt = "Leave your name, number, and reason. It stays on this phone."
                transcript += "system: $prompt"
                voice.speak(prompt)
                val heard = capture(transport, wav, cellular, 20000)
                transcript += "caller: ${if (heard) "message" else "(silence)"}"
                voice.speak("Message saved on this phone.")
                "__voicemail"
            }
            NodeKind.REJECT -> {
                transcript += "system: ${node.config.rejectReason}"
                CallDirector.disconnect()
                "__rejected"
            }
        }
    }

    private suspend fun connectHuman(
        node: FlowNode,
        rules: Rules,
        transport: AudioTransport,
        wav: WavWriter,
        cellular: Int,
        transcript: MutableList<String>,
    ): String {
        val ext = rules.handsetExtension.ifBlank { "1000" }
        val sipReady = cellular > 0 && PbxBridge.loaded && PbxBridge.nativeExtensionRegistered(ext)
        if (sipReady) {
            val sip = PbxBridge.nativeInviteExtension(ext)
            if (sip > 0 && awaitSipUp(sip)) {
                if (PbxBridge.nativeBridge(cellular, sip) == 0) {
                    transcript += "system: bridged to extension $ext"
                    val remoteHungUp = pumpBridge(transport, wav, cellular, sip)
                    PbxBridge.nativeUnbridge(cellular)
                    PbxBridge.nativeHangup(sip)
                    if (!remoteHungUp || CallDirector.phase.value == "idle") return "__passed"
                } else {
                    PbxBridge.nativeHangup(sip)
                }
            } else if (sip > 0) {
                PbxBridge.nativeHangup(sip)
            }
        }
        CallDirector.routeHuman(node.config.route == "speaker")
        transport.stopStream()
        while (CallDirector.phase.value != "idle") delay(200)
        return "__passed"
    }

    private suspend fun awaitSipUp(sip: Int): Boolean {
        val deadline = System.currentTimeMillis() + 20000
        while (System.currentTimeMillis() < deadline && CallDirector.phase.value != "idle") {
            val event = PbxBridge.nativePollEvent()
            if (event.startsWith("sip-up|$sip|")) return true
            if (isChannelEvent(event, "sip-down", sip)) return false
            delay(if (event.isEmpty()) 40 else 0)
        }
        return false
    }

    private suspend fun pumpBridge(transport: AudioTransport, wav: WavWriter, cellular: Int, sip: Int): Boolean {
        val buf = ByteArray(640)
        while (CallDirector.phase.value != "idle") {
            val event = PbxBridge.nativePollEvent()
            if (isChannelEvent(event, "sip-down", sip)) return true
            val n = transport.readDownlinkPcm(buf)
            if (n > 1) {
                val shorts = buf.toShorts(n - (n % 2))
                wav.write(shorts)
                PbxBridge.nativePushDownlink(cellular, shorts)
                val up = ShortArray(shorts.size)
                val pulled = PbxBridge.nativePullUplink(cellular, up)
                if (pulled > 0) transport.writeUplinkPcm(up.copyOf(pulled).toPcmBytes())
            } else {
                val up = ShortArray(160)
                val pulled = PbxBridge.nativePullUplink(cellular, up)
                if (pulled > 0) transport.writeUplinkPcm(up.copyOf(pulled).toPcmBytes())
                delay(20)
            }
        }
        return false
    }

    private fun isChannelEvent(event: String, kind: String, id: Int): Boolean {
        val prefix = "$kind|$id"
        if (!event.startsWith(prefix)) return false
        val next = event.getOrNull(prefix.length)
        return next == null || next == '|'
    }

    private suspend fun awaitDigit(
        transport: AudioTransport,
        dtmf: GoertzelDtmfDetector,
        wav: WavWriter,
        cellular: Int,
        timeoutMs: Long,
    ): Char? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(640)
        while (System.currentTimeMillis() < deadline && CallDirector.phase.value != "idle") {
            val n = transport.readDownlinkPcm(buf)
            if (n > 1) {
                val shorts = buf.toShorts(n - (n % 2))
                wav.write(shorts)
                if (cellular > 0 && PbxBridge.loaded) {
                    PbxBridge.nativePushDownlink(cellular, shorts)
                    val up = ShortArray(shorts.size)
                    val pulled = PbxBridge.nativePullUplink(cellular, up)
                    if (pulled > 0) transport.writeUplinkPcm(up.copyOf(pulled).toPcmBytes())
                }
                val digit = dtmf.push(shorts)
                if (digit != null) return digit
            } else {
                delay(20)
            }
        }
        return if (CallDirector.phase.value == "idle") null else ' '
    }

    private suspend fun capture(transport: AudioTransport, wav: WavWriter, cellular: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(640)
        var voiced = false
        while (System.currentTimeMillis() < deadline && CallDirector.phase.value != "idle") {
            val n = transport.readDownlinkPcm(buf)
            if (n > 1) {
                val shorts = buf.toShorts(n - (n % 2))
                wav.write(shorts)
                if (cellular > 0 && PbxBridge.loaded) PbxBridge.nativePushDownlink(cellular, shorts)
                if (shorts.any { kotlin.math.abs(it.toInt()) > 1200 }) voiced = true
            } else {
                delay(20)
            }
        }
        return voiced
    }
}

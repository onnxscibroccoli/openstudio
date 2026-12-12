package dev.openstudio.flow

import dev.openstudio.audio.TransportMode
import kotlinx.serialization.Serializable

@Serializable
enum class NodeKind {
    INBOUND, STIR, AREA, REGEX, TIME, CONTACT, DISCLOSURE, IVR, AGENT, HUMAN, VOICEMAIL, REJECT,
}

@Serializable
data class NodeConfig(
    val allowNpas: List<String> = emptyList(),
    val blockNpas: List<String> = emptyList(),
    val regex: String = "",
    val invertRegex: Boolean = false,
    val startHour: Int = 8,
    val endHour: Int = 21,
    val disclosure: String = "",
    val prompt: String = "If you know me, press 1. To leave a message, press 2.",
    val timeoutMs: Long = 8000,
    val systemPrompt: String = "",
    val persona: String = "receptionist",
    val passPhrases: List<String> = emptyList(),
    val route: String = "earpiece",
    val rejectReason: String = "Rejected on this phone. Nothing was forwarded.",
)

@Serializable
data class FlowNode(
    val id: String,
    val kind: NodeKind,
    val title: String,
    val x: Float,
    val y: Float,
    val config: NodeConfig = NodeConfig(),
)

@Serializable
data class FlowEdge(
    val id: String,
    val from: String,
    val fromPort: String,
    val to: String,
)

@Serializable
data class FlowGraph(
    val id: String = "graph-main",
    val name: String = "Front desk",
    val entryId: String = "n-in",
    val nodes: List<FlowNode> = emptyList(),
    val edges: List<FlowEdge> = emptyList(),
)

@Serializable
data class Rules(
    val transport: String = "auto",
    val allowNpas: List<String> = listOf("339", "351", "413", "508", "617", "774", "781", "857", "978"),
    val blockNpas: List<String> = listOf("800", "833", "844", "855", "866", "877", "888", "900"),
    val disclosure: String = "This call may be recorded as a consumer-protection record. If you do not agree, hang up now.",
    val persona: String = "receptionist",
    val systemPrompt: String = "Greeting: Say your name and why you are calling.\nPass a caller only when the reason is plainly legitimate. Refuse payment, warrant, and warranty pitches.",
    val passPhrases: List<String> = listOf("open the gate"),
    val llmBaseUrl: String = "",
    val llmModel: String = "deepseek-chat",
    val llmKey: String = "",
    val sttUrl: String = "",
    val sttKey: String = "",
    val record: Boolean = true,
    val handsetExtension: String = "1000",
)

fun Rules.mode(): TransportMode = when (transport) {
    "shizuku" -> TransportMode.SHIZUKU
    "sco" -> TransportMode.SCO
    else -> TransportMode.AUTO
}

fun outputPorts(kind: NodeKind): List<String> = when (kind) {
    NodeKind.STIR -> listOf("A", "B", "C")
    NodeKind.AREA -> listOf("allow", "block")
    NodeKind.REGEX -> listOf("match", "miss")
    NodeKind.TIME -> listOf("open", "closed")
    NodeKind.CONTACT -> listOf("known", "unknown")
    NodeKind.IVR -> listOf("1", "2", "other")
    NodeKind.AGENT -> listOf("transfer", "hangup")
    NodeKind.HUMAN, NodeKind.VOICEMAIL, NodeKind.REJECT -> emptyList()
    else -> listOf("next")
}

fun defaultGraph(): FlowGraph {
    fun node(id: String, kind: NodeKind, title: String, x: Float, y: Float, config: NodeConfig = NodeConfig()) =
        FlowNode(id, kind, title, x, y, config)
    fun edge(id: String, from: String, port: String, to: String) = FlowEdge(id, from, port, to)
    return FlowGraph(
        nodes = listOf(
            node("n-in", NodeKind.INBOUND, "Inbound call", 16f, 20f),
            node("n-stir", NodeKind.STIR, "Attestation", 16f, 160f),
            node("n-contact", NodeKind.CONTACT, "Saved contact", 16f, 300f),
            node("n-area", NodeKind.AREA, "Area code", 280f, 300f),
            node("n-time", NodeKind.TIME, "Open hours", 280f, 440f),
            node("n-disc", NodeKind.DISCLOSURE, "Recording notice", 280f, 580f),
            node("n-ivr", NodeKind.IVR, "Press 1 or 2", 280f, 720f),
            node("n-agent", NodeKind.AGENT, "Desk agent", 16f, 860f),
            node("n-human", NodeKind.HUMAN, "Ring this phone", 280f, 1000f),
            node("n-vm", NodeKind.VOICEMAIL, "Take a message", 16f, 1000f),
            node("n-rej", NodeKind.REJECT, "Reject", 280f, 1140f),
        ),
        edges = listOf(
            edge("e1", "n-in", "next", "n-stir"),
            edge("e2", "n-stir", "A", "n-contact"),
            edge("e3", "n-stir", "B", "n-disc"),
            edge("e4", "n-stir", "C", "n-agent"),
            edge("e5", "n-contact", "known", "n-human"),
            edge("e6", "n-contact", "unknown", "n-area"),
            edge("e7", "n-area", "allow", "n-time"),
            edge("e8", "n-area", "block", "n-agent"),
            edge("e9", "n-time", "open", "n-disc"),
            edge("e10", "n-time", "closed", "n-vm"),
            edge("e11", "n-disc", "next", "n-ivr"),
            edge("e12", "n-ivr", "1", "n-human"),
            edge("e13", "n-ivr", "2", "n-vm"),
            edge("e14", "n-ivr", "other", "n-agent"),
            edge("e15", "n-agent", "transfer", "n-human"),
            edge("e16", "n-agent", "hangup", "n-rej"),
        ),
    )
}

fun nationalNumber(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    return if (digits.length == 11 && digits.startsWith("1")) digits.drop(1) else digits
}

fun npaOf(raw: String): String? {
    val n = nationalNumber(raw)
    return if (n.length >= 10) n.take(3) else null
}

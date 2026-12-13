package dev.openstudio.telecom

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import dev.openstudio.flow.NodeKind
import dev.openstudio.flow.StudioRepository
import dev.openstudio.flow.nationalNumber
import dev.openstudio.flow.npaOf
import dev.openstudio.frontdesk.DeskConfig

class OpenStudioScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (Build.VERSION.SDK_INT >= 29 && details.callDirection != Call.Details.DIRECTION_INCOMING) return
        val number = details.handle?.schemeSpecificPart ?: ""
        if (isEmergency(number)) {
            // Never intercept, reject, or auto-answer emergency calls.
            CallDirector.remember(number, callerName(details), stirOf(details), ScreenAction.RING)
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val name = callerName(details)
        val stir = stirOf(details)
        // Android delivers callbacks to the user-authorized screening role; the dialer role is not required.
        val proposed = runCatching { fastAction(number, name, stir) }.getOrDefault(ScreenAction.RING)
        val action = if (proposed == ScreenAction.SCREEN && !dev.openstudio.audio.AudioTransportFactory.cellularSupported) {
            ScreenAction.RING
        } else proposed
        CallDirector.remember(number, name, stir, action)
        val response = CallResponse.Builder()
        when (action) {
            ScreenAction.REJECT -> response.setRejectCall(true).setDisallowCall(true).setSkipNotification(false)
            ScreenAction.RING -> Unit
            ScreenAction.SCREEN -> if (Build.VERSION.SDK_INT >= 29) {
                response.setSilenceCall(true).setSkipNotification(false)
            } else Unit
        }
        respondToCall(details, response.build())
    }

    private fun isEmergency(number: String): Boolean {
        val digits = number.filter { it.isDigit() }
        return digits == "911" || digits == "112" || digits.endsWith("911") || digits.endsWith("112")
    }

    private fun callerName(details: Call.Details): String? {
        val posted = details.callerDisplayName?.toString()?.takeIf { it.isNotBlank() }
        if (posted != null) return posted
        if (Build.VERSION.SDK_INT >= 30) {
            return details.contactDisplayName?.toString()?.takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun stirOf(details: Call.Details): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "B"
        return when (details.callerNumberVerificationStatus) {
            Connection.VERIFICATION_STATUS_PASSED -> "A"
            Connection.VERIFICATION_STATUS_FAILED -> "C"
            else -> "B"
        }
    }

    private fun fastAction(number: String, name: String?, stir: String): ScreenAction {
        // Immediate spam path: area codes listed in the front-desk config go straight to the automation.
        val npa = npaOf(number)
        if (npa != null && npa in DeskConfig().screenAreaCodes) {
            return ScreenAction.SCREEN
        }

        val graph = StudioRepository.graph()
        val rules = StudioRepository.rules()
        var node = graph.nodes.find { it.id == graph.entryId } ?: return ScreenAction.RING
        repeat(12) {
            val port = when (node.kind) {
                NodeKind.INBOUND -> "next"
                NodeKind.STIR -> if (stir == "A") "A" else if (stir == "C") "C" else "B"
                NodeKind.CONTACT -> if (name != null) "known" else "unknown"
                NodeKind.AREA -> {
                    val allow = (rules.allowNpas + node.config.allowNpas).toSet()
                    val block = (rules.blockNpas + node.config.blockNpas).toSet()
                    val n = npaOf(number)
                    if (n == null || n in block || n !in allow) "block" else "allow"
                }
                NodeKind.REGEX -> {
                    val source = node.config.regex
                    if (source.isBlank()) "miss" else {
                        val hit = runCatching {
                            Regex(source, RegexOption.IGNORE_CASE).containsMatchIn(number) ||
                                (name != null && Regex(source, RegexOption.IGNORE_CASE).containsMatchIn(name)) ||
                                Regex(source, RegexOption.IGNORE_CASE).containsMatchIn(nationalNumber(number))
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
                NodeKind.REJECT -> return ScreenAction.REJECT
                NodeKind.HUMAN -> return ScreenAction.RING
                else -> return ScreenAction.SCREEN
            }
            val edge = graph.edges.find { it.from == node.id && it.fromPort == port } ?: return ScreenAction.RING
            node = graph.nodes.find { it.id == edge.to } ?: return ScreenAction.RING
        }
        return ScreenAction.RING
    }
}

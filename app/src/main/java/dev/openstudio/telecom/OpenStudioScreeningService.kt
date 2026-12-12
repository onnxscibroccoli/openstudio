package dev.openstudio.telecom

import android.app.role.RoleManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import dev.openstudio.flow.NodeKind
import dev.openstudio.flow.StudioRepository
import dev.openstudio.flow.nationalNumber
import dev.openstudio.flow.npaOf

class OpenStudioScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (Build.VERSION.SDK_INT >= 29 && details.callDirection != Call.Details.DIRECTION_INCOMING) return
        val number = details.handle?.schemeSpecificPart ?: ""
        val name = callerName(details)
        val stir = stirOf(details)
        val dialer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true
        } else {
            false
        }
        val proposed = if (dialer) fastAction(number, name, stir) else ScreenAction.RING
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
                    val npa = npaOf(number)
                    if (npa == null || npa in block || npa !in allow) "block" else "allow"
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

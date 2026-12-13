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
        val action = if (proposed == ScreenAction.SCREEN && !dev.openstudio.audio.AudioTransportFactory.automationAllowed) {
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
        val config = dev.openstudio.frontdesk.DeskSettings.config()
        val normalized = DeskConfig.normalize(number)
        if (normalized != null && config.allowedNumbers.any { DeskConfig.normalize(it) == normalized }) return ScreenAction.RING
        if (dev.openstudio.frontdesk.DeskSettings.blocked(number)) return ScreenAction.REJECT
        if (!config.ringFirst || (normalized != null && normalized.take(3) in config.screenAreaCodes)) return ScreenAction.SCREEN
        return ScreenAction.RING
    }
}

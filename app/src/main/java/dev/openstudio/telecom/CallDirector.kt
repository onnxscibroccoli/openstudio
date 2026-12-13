package dev.openstudio.telecom

import android.content.Intent
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import kotlinx.coroutines.flow.MutableStateFlow

data class LiveCall(
    val number: String,
    val name: String?,
    val stir: String,
)

enum class ScreenAction { REJECT, RING, SCREEN }

object CallDirector {
    @Volatile var inCall: OpenStudioInCallService? = null
    @Volatile var call: Call? = null
    @Volatile var action: ScreenAction = ScreenAction.RING
    val live = MutableStateFlow<LiveCall?>(null)
    val phase = MutableStateFlow("idle")

    fun remember(number: String, name: String?, stir: String, action: ScreenAction) {
        this.action = action
        live.value = LiveCall(number, name, stir)
    }

    private fun isEmergency(number: String): Boolean {
        val digits = number.filter { it.isDigit() }
        return digits == "911" || digits == "112" || digits.endsWith("911") || digits.endsWith("112")
    }

    fun onCallAdded(service: OpenStudioInCallService, added: Call) {
        inCall = service
        call = added
        val number = added.details?.handle?.schemeSpecificPart ?: ""
        if (isEmergency(number)) {
            action = ScreenAction.RING
            service.setAudioRoute(CallAudioState.ROUTE_EARPIECE)
            phase.value = "ringing"
            return
        }
        val currentAction = if (added.state != Call.STATE_RINGING ||
            (action == ScreenAction.SCREEN && !dev.openstudio.audio.AudioTransportFactory.cellularSupported)) {
            ScreenAction.RING
        } else action
        action = ScreenAction.RING // Never reuse a previous decision for a later/outgoing call.
        when (currentAction) {
            ScreenAction.REJECT -> added.reject(false, null)
            ScreenAction.RING -> {
                service.setAudioRoute(CallAudioState.ROUTE_EARPIECE)
                phase.value = "ringing"
            }
            ScreenAction.SCREEN -> {
                added.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
                routeMachine()
                phase.value = "screening"
                val intent = Intent(service, CallSessionService::class.java)
                if (Build.VERSION.SDK_INT >= 26) service.startForegroundService(intent) else service.startService(intent)
            }
        }
    }

    fun onCallRemoved(removed: Call) {
        if (call == removed) {
            call = null
            phase.value = "idle"
        }
    }

    fun routeMachine() {
        val mode = dev.openstudio.flow.StudioRepository.rules().transport
        val route = if (mode == "shizuku") CallAudioState.ROUTE_EARPIECE else CallAudioState.ROUTE_BLUETOOTH
        inCall?.setAudioRoute(route)
    }

    fun routeHuman(speaker: Boolean) {
        inCall?.setAudioRoute(if (speaker) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE)
    }

    fun disconnect() {
        call?.disconnect()
    }
}

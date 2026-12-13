package dev.openstudio.telecom

import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import dev.openstudio.audio.AudioTransportFactory
import dev.openstudio.frontdesk.DeskConfig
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

    private val main = Handler(Looper.getMainLooper())
    private var ringTimeout: Runnable? = null

    fun remember(number: String, name: String?, stir: String, action: ScreenAction) {
        this.action = action
        live.value = LiveCall(number, name, stir)
    }

    private fun isEmergency(number: String): Boolean {
        val digits = number.filter { it.isDigit() }
        return digits == "911" || digits == "112" || digits.endsWith("911") || digits.endsWith("112")
    }

    fun onCallAdded(service: OpenStudioInCallService, added: Call) {
        cancelRingTimeout()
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
            (action == ScreenAction.SCREEN && !AudioTransportFactory.cellularSupported)) {
            ScreenAction.RING
        } else action
        action = ScreenAction.RING // Never reuse a previous decision for a later/outgoing call.
        when (currentAction) {
            ScreenAction.REJECT -> added.reject(false, null)
            ScreenAction.RING -> {
                service.setAudioRoute(CallAudioState.ROUTE_EARPIECE)
                phase.value = "ringing"
                scheduleReceptionistTimeout(added)
            }
            ScreenAction.SCREEN -> answerIntoReceptionist(service, added)
        }
    }

    private fun scheduleReceptionistTimeout(added: Call) {
        val config = DeskConfig()
        val timeoutMs = config.ringSeconds * 1000L
        val task = Runnable {
            if (call === added && added.state == Call.STATE_RINGING && AudioTransportFactory.cellularSupported) {
                answerIntoReceptionist(inCall, added)
            }
        }
        ringTimeout = task
        main.postDelayed(task, timeoutMs)
    }

    private fun answerIntoReceptionist(service: OpenStudioInCallService?, added: Call) {
        cancelRingTimeout()
        added.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY)
        routeMachine()
        phase.value = "screening"
        val ctx = service ?: return
        val intent = Intent(ctx, CallSessionService::class.java)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent) else ctx.startService(intent)
    }

    private fun cancelRingTimeout() {
        ringTimeout?.let { main.removeCallbacks(it) }
        ringTimeout = null
    }

    fun onCallRemoved(removed: Call) {
        if (call == removed) {
            cancelRingTimeout()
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

package dev.openstudio.telecom

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.VideoProfile
import dev.openstudio.audio.AudioTransportFactory
import dev.openstudio.frontdesk.DeskSettings
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

data class LiveCall(val number: String, val name: String?, val stir: String)
enum class ScreenAction { REJECT, RING, SCREEN }

object CallDirector {
    @Volatile var inCall: OpenStudioInCallService? = null
    @Volatile var call: Call? = null
    val live = MutableStateFlow<LiveCall?>(null)
    val visibleCalls = MutableStateFlow<List<Call>>(emptyList())
    val phase = MutableStateFlow("idle")
    val diagnostic = MutableStateFlow("Receptionist ready; live automation is opt-in.")
    private data class Decision(val live: LiveCall, val action: ScreenAction, val at: Long)
    private var pending: Decision? = null
    private val main = Handler(Looper.getMainLooper())
    private var ringTimeout: Runnable? = null
    private var activationTimeout: Runnable? = null
    private var machinePending = false
    private var screen = false
    private var previousMute = false
    private var token: String? = null
    private val calls = mutableSetOf<Call>()

    fun remember(number: String, name: String?, stir: String, action: ScreenAction) {
        pending = Decision(LiveCall(number, name, stir), action, SystemClock.elapsedRealtime())
    }
    fun onCallAdded(service: OpenStudioInCallService, added: Call) {
        calls += added
        visibleCalls.value = calls.toList()
        if (calls.size > 1) {
            cancelTimers()
            takeover()
            diagnostic.value = "Multiple calls present; automatic answering paused."
            return
        }
        inCall = service; call = added
        val number = added.details.handle?.schemeSpecificPart.orEmpty()
        val decision = pending?.takeIf { it.live.number == number && SystemClock.elapsedRealtime() - it.at < 15000 }
        pending = null
        live.value = decision?.live ?: LiveCall(number, added.details.callerDisplayName?.toString(), "B")
        phase.value = if (added.state == Call.STATE_RINGING) "ringing" else "human"
        val emergency = added.details.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE) ||
            number.filter(Char::isDigit).let { it.length < 7 }
        if (added.state != Call.STATE_RINGING || emergency) return
        if (decision?.action == ScreenAction.REJECT) { runCatching { added.reject(false, null) }.onFailure { diagnostic.value = "Reject failed: ${it.javaClass.simpleName}" }; return }
        if (!AudioTransportFactory.automationAllowed) return
        screen = decision?.action == ScreenAction.SCREEN
        if (screen || !DeskSettings.config().ringFirst) answerIntoReceptionist()
        else {
            val task = Runnable {
                if (call === added && calls.size == 1 && added.state == Call.STATE_RINGING && AudioTransportFactory.automationAllowed) answerIntoReceptionist()
            }
            ringTimeout = task
            main.postDelayed(task, DeskSettings.config().ringSeconds * 1000L)
        }
    }
    fun onStateChanged(changed: Call, state: Int) {
        if (call !== changed) return
        if (state != Call.STATE_RINGING) cancelRingTimeout()
        when (state) {
            Call.STATE_ACTIVE -> if (machinePending) startSession() else if (token == null) { phase.value = "human" }
            Call.STATE_DISCONNECTED -> endSession()
            Call.STATE_HOLDING -> takeover()
        }
    }
    private fun answerIntoReceptionist() {
        val current = call ?: return
        if (current.state != Call.STATE_RINGING || !AudioTransportFactory.automationAllowed || calls.size != 1) return
        cancelRingTimeout()
        machinePending = true
        phase.value = "answering"
        try {
            current.answer(VideoProfile.STATE_AUDIO_ONLY)
            val task = Runnable {
                if (machinePending && call === current) {
                    machinePending = false
                    phase.value = if (current.state == Call.STATE_RINGING) "ringing" else "human"
                    diagnostic.value = "Telecom did not activate the call within ten seconds."
                }
            }
            activationTimeout = task; main.postDelayed(task, 10000)
        } catch (e: Exception) { machinePending = false; diagnostic.value = "Answer failed: ${e.javaClass.simpleName}" }
    }
    private fun startSession() {
        val service = inCall ?: return
        machinePending = false
        activationTimeout?.let(main::removeCallbacks); activationTimeout = null
        token = UUID.randomUUID().toString()
        previousMute = service.callAudioState?.isMuted ?: false
        try {
            service.setMuted(true)
            routeMachine()
            phase.value = "screening"
            service.startForegroundService(Intent(service, CallSessionService::class.java)
                .putExtra("session", token).putExtra("screen", screen))
        } catch (e: Exception) {
            diagnostic.value = "Session start failed: ${e.javaClass.simpleName}"
            takeover()
        }
    }
    fun sessionMatches(id: String?) = id != null && token == id && call?.state == Call.STATE_ACTIVE
    fun sessionFinished(id: String, success: Boolean) {
        if (token != id) return
        token = null
        restoreMute()
        if (success) runCatching { call?.disconnect() }.onFailure { diagnostic.value = "Hangup failed: ${it.javaClass.simpleName}" } else { phase.value = "human"; routeHuman(false) }
    }
    private fun restoreMute() { runCatching { inCall?.setMuted(previousMute) } }
    fun takeover() {
        cancelTimers()
        machinePending = false
        val wasMachine = token != null
        token = null
        inCall?.let { it.stopService(Intent(it, CallSessionService::class.java)) }
        if (wasMachine) restoreMute()
        phase.value = if (call?.state == Call.STATE_RINGING) "ringing" else if (call == null) "idle" else "human"
    }
    fun answerHuman(target: Call? = call) {
        if (target == null || target !in calls) return
        takeover()
        call = target
        live.value = LiveCall(target.details.handle?.schemeSpecificPart.orEmpty(), target.details.callerDisplayName?.toString(), "B")
        runCatching {
            if (target.state == Call.STATE_RINGING) target.answer(VideoProfile.STATE_AUDIO_ONLY)
            else if (target.state == Call.STATE_HOLDING) target.unhold()
        }.onFailure { diagnostic.value = "Answer/resume failed: ${it.javaClass.simpleName}" }
        phase.value = if (target.state == Call.STATE_RINGING) "ringing" else "human"
    }
    private fun cancelRingTimeout() { ringTimeout?.let(main::removeCallbacks); ringTimeout = null }
    private fun cancelTimers() { cancelRingTimeout(); activationTimeout?.let(main::removeCallbacks); activationTimeout = null }
    private fun endSession() { takeover(); phase.value = "idle" }
    fun onCallRemoved(removed: Call) {
        calls -= removed
        visibleCalls.value = calls.toList()
        if (call === removed) {
            endSession()
            call = calls.firstOrNull()
            val remaining = call
            if (remaining == null) { live.value = null; inCall = null }
            else {
                live.value = LiveCall(remaining.details.handle?.schemeSpecificPart.orEmpty(), remaining.details.callerDisplayName?.toString(), "B")
                phase.value = if (remaining.state == Call.STATE_RINGING) "ringing" else "human"
            }
        }
    }
    fun routeMachine() { inCall?.setAudioRoute(CallAudioState.ROUTE_EARPIECE) }
    fun routeHuman(speaker: Boolean) { inCall?.setAudioRoute(if (speaker) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_EARPIECE) }
    fun disconnect() { takeover(); runCatching { call?.disconnect() }.onFailure { diagnostic.value = "Hangup failed: ${it.javaClass.simpleName}" } }
}

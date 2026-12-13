package dev.openstudio.ui

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.openstudio.frontdesk.*
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun FrontDeskScreen() {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("frontdesk", 0) }
    var config by remember { mutableStateOf(runCatching { DeskConfig.parse(prefs.getString("config", "") ?: "") }.getOrDefault(DeskConfig())) }
    var draft by remember { mutableStateOf(DeskConfig.encode(config)) }
    var status by remember { mutableStateOf("Local configuration ready. No cloud API required.") }
    var number by remember { mutableStateOf("") }
    var desk by remember { mutableStateOf(FrontDesk(config)) }
    var prompt by remember { mutableStateOf("") }
    var route by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var speechReady by remember { mutableStateOf(false) }
    var speechStatus by remember { mutableStateOf("Finding offline voice…") }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) {
        val holder = arrayOfNulls<TextToSpeech>(1)
        val tts = TextToSpeech(context) { result ->
            val instance = holder[0]
            if (result == TextToSpeech.SUCCESS && instance != null) {
                val voice = instance.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == Locale.US.language }.maxByOrNull { it.quality }
                if (voice != null && instance.setVoice(voice) == TextToSpeech.SUCCESS) {
                    speechReady = true; speechStatus = "Offline voice: ${voice.name}"
                } else speechStatus = "No offline English voice installed. Preview text remains available."
            } else speechStatus = "Text-to-speech unavailable."
        }
        holder[0] = tts
        engine = tts
        onDispose { tts.stop(); tts.shutdown() }
    }
    fun publish(text: String) {
        prompt = text
        route = desk.route?.name ?: "Waiting for selection"
        generation++
        if (speechReady && desk.stage != DeskStage.RINGING) engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "desk-$generation")
    }
    LaunchedEffect(generation, running) {
        if (!running || desk.stage == DeskStage.FINISHED) return@LaunchedEffect
        // Wait for speech completion before beginning the inter-option delay.
        if (speechReady && desk.stage != DeskStage.RINGING) {
            delay(500)
            repeat(100) { if (engine?.isSpeaking == true) delay(100) }
        }
        delay((if (desk.stage == DeskStage.RINGING) config.ringSeconds else config.waitSeconds) * 1000L)
        publish(desk.timeout())
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Local front desk", style = MaterialTheme.typography.headlineSmall)
        Text("Live receptionist: 25-second no-answer handoff, menu, bounded screening and consent-based voicemail. Preview below runs locally.")
        LiveDeskControls()
        Text(speechStatus)
        OutlinedTextField(number, { number = it }, label = { Text("Test caller number (optional)") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            desk = FrontDesk(config)
            running = true
            publish(desk.begin(number))
        }) { Text("Start menu preview") }
        Text(prompt)
        Text(route)
        if (desk.stage == DeskStage.RINGING && running) {
            Button(onClick = { if (desk.answer()) { running = false; publish(desk.prompt()) } }) { Text("Simulate answering handset") }
            OutlinedButton(onClick = { publish(desk.timeout()) }) { Text("Simulate no answer") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf('1', '2', '3').forEach { digit ->
                Button(enabled = running && desk.stage != DeskStage.RINGING, onClick = { publish(desk.digit(digit)) }) { Text(digit.toString()) }
            }
            OutlinedButton(onClick = { running = false; engine?.stop() }) { Text("Stop") }
        }
        OutlinedButton(onClick = { publish(LocalScreenPrompts.prompt(kotlin.random.Random.nextInt(LocalScreenPrompts.combinationCount))); running = false }) { Text("Preview screening prompt") }
        Text("Configuration JSON — paste or edit, then validate and apply.", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(draft, { draft = it }, modifier = Modifier.fillMaxWidth().height(360.dp), label = { Text("Front desk configuration") })
        Button(onClick = {
            runCatching { DeskConfig.parse(draft) }.onSuccess {
                config = it
                DeskSettings.save(it)
                draft = DeskConfig.encode(it)
                running = false; engine?.stop(); status = "Valid configuration saved."
            }.onFailure { status = "Not saved: ${it.message}" }
        }) { Text("Validate and apply") }
        OutlinedButton(onClick = { draft = DeskConfig.encode(DeskConfig()) }) { Text("Load default into editor") }
        Text(status)
    }
}

@Composable
private fun LiveDeskControls() {
    val phase by dev.openstudio.telecom.CallDirector.phase.collectAsState()
    val diagnostic by dev.openstudio.telecom.CallDirector.diagnostic.collectAsState()
    val bridge by dev.openstudio.shizuku.ShizukuBridgeManager.connectionStatus.collectAsState()
    val live by dev.openstudio.telecom.CallDirector.live.collectAsState()
    val calls by dev.openstudio.telecom.CallDirector.visibleCalls.collectAsState()
    var enabled by remember { mutableStateOf(DeskSettings.enabled) }
    var testing by remember { mutableStateOf(DeskSettings.testMode) }
    var verified by remember { mutableStateOf(DeskSettings.verified) }
    Text("Call: $phase | ${live?.number.orEmpty()}")
    Text(bridge)
    Text(diagnostic)
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Switch(enabled, onCheckedChange = { enabled = it; DeskSettings.enabled = it })
        Text("Enable receptionist")
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Switch(testing, onCheckedChange = { testing = it; DeskSettings.testMode = it })
        Text("Handset test mode (audio unverified)")
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(verified, onCheckedChange = { verified = it; DeskSettings.verified = it })
        Text("I confirmed caller hears prompts and keys 1/2/3 route correctly on this firmware.")
    }
    Text("Enable the Phone and Call screening roles in Rules, connect Shizuku, and install an offline English voice. Test mode allows the full flow before confirmation; it does not establish hardware support. Disable test mode after testing.")
    if (live != null && phase != "idle") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dev.openstudio.telecom.CallDirector.answerHuman() }) { Text(if (phase == "ringing") "Answer" else "Take over") }
            OutlinedButton(onClick = { dev.openstudio.telecom.CallDirector.disconnect() }) { Text("End call") }
        }
    }
    if (calls.size > 1) {
        Text("Multiple calls: automation paused. Select a call to answer or resume.")
        calls.forEach { target ->
            OutlinedButton(onClick = { dev.openstudio.telecom.CallDirector.answerHuman(target) }) {
                Text("Answer / resume ${target.details.handle?.schemeSpecificPart.orEmpty()}")
            }
        }
    }
    OutlinedButton(onClick = { DeskSettings.clearBlocked() }) { Text("Clear reviewed block list") }
}

package dev.openstudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.openstudio.audio.AudioTransportFactory
import dev.openstudio.flow.StudioRepository
import dev.openstudio.pbx.PbxBridge
import dev.openstudio.shizuku.ShizukuBridgeManager

@Composable
fun SettingsAndRulesScreen(
    onCallScreening: () -> Unit = {},
    onDialer: () -> Unit = {},
    onBattery: () -> Unit = {},
    onShizuku: () -> Unit = {},
) {
    val bridgeStatus by ShizukuBridgeManager.connectionStatus.collectAsStateWithLifecycle()
    var rules by remember { mutableStateOf(StudioRepository.rules()) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("This phone", style = MaterialTheme.typography.headlineSmall)
        Text(bridgeStatus)
        Text(if (PbxBridge.loaded) "Local PBX port ${PbxBridge.boundPort}. Extension ${rules.handsetExtension}." else "PBX native library is not loaded in this process.")
        Text(AudioTransportFactory.cellularUnavailableReason)
        Button(onClick = onShizuku) { Text("Connect Shizuku") }
        Button(onClick = onCallScreening) { Text("Become call screener") }
        Button(onClick = onDialer) { Text("Become the phone app") }
        Button(onClick = onBattery) { Text("Ignore battery limits") }
        Field("Allow area codes", rules.allowNpas.joinToString(",")) {
            rules = rules.copy(allowNpas = splitCodes(it))
            StudioRepository.saveRules(rules)
        }
        Field("Block area codes", rules.blockNpas.joinToString(",")) {
            rules = rules.copy(blockNpas = splitCodes(it))
            StudioRepository.saveRules(rules)
        }
        Field("Disclosure", rules.disclosure) {
            rules = rules.copy(disclosure = it)
            StudioRepository.saveRules(rules)
        }
        Field("Persona receptionist or waster", rules.persona) {
            rules = rules.copy(persona = it.ifBlank { "receptionist" })
            StudioRepository.saveRules(rules)
        }
        Field("Agent prompt", rules.systemPrompt) {
            rules = rules.copy(systemPrompt = it)
            StudioRepository.saveRules(rules)
        }
        Field("Pass phrases", rules.passPhrases.joinToString(",")) {
            rules = rules.copy(passPhrases = it.split(",").map { phrase -> phrase.trim() }.filter { phrase -> phrase.isNotEmpty() })
            StudioRepository.saveRules(rules)
        }
        Field("Model base URL", rules.llmBaseUrl) {
            rules = rules.copy(llmBaseUrl = it)
            StudioRepository.saveRules(rules)
        }
        Field("Model name", rules.llmModel) {
            rules = rules.copy(llmModel = it)
            StudioRepository.saveRules(rules)
        }
        Field("Model key, stored on this phone", rules.llmKey) {
            rules = rules.copy(llmKey = it)
            StudioRepository.saveRules(rules)
        }
        Field("Speech URL", rules.sttUrl) {
            rules = rules.copy(sttUrl = it)
            StudioRepository.saveRules(rules)
        }
        Field("Speech key", rules.sttKey) {
            rules = rules.copy(sttKey = it)
            StudioRepository.saveRules(rules)
        }
        Text("Handset setup")
        Text("1. Build this project in Android Studio and install it on the phone that has the SIM. An emulator has no cellular modem.")
        Text("2. Turn on Wireless debugging, pair Shizuku, then tap Bind Shizuku.")
        Text("3. Accept both role prompts: call screening and phone app. Screening alone cannot answer into the flow.")
        Text("4. Allow microphone, phone, contacts, Bluetooth, and notifications. Then exempt battery limits.")
        Text("5. Shizuku Connected confirms authorization and the service handshake, not cellular audio support.")
        Text("6. Cellular IVR, recording and AI answering remain unavailable until a duplex transport is verified. Normal calls continue to ring.")
        Text("7. The PBX is available only on this device at 127.0.0.1:${PbxBridge.boundPort}; LAN exposure is disabled pending hardening.")

    }
}

@Composable
private fun RowOfModes(current: String, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("auto", "shizuku", "sco").forEach { mode ->
            Button(onClick = { onPick(mode) }, enabled = current != mode) {
                Text(if (current == mode) "$mode selected" else mode)
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = Modifier)
}

private fun splitCodes(raw: String): List<String> {
    return raw.split(",", " ", "\n").map { it.trim() }.filter { it.length == 3 && it.all { ch -> ch.isDigit() } }
}

package dev.openstudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.openstudio.shizuku.ShizukuBridgeManager

data class SetupSnapshot(val dialer: Boolean, val screening: Boolean, val screeningAvailable: Boolean,
                         val missingPermissions: List<String>, val missingOptionalPermissions: List<String>, val batteryExempt: Boolean)

@Composable
fun HandsetSetupScreen(state: SetupSnapshot, message: String, onDialer: () -> Unit,
                       onScreening: () -> Unit, onPermissions: () -> Unit, onShizuku: () -> Unit,
                       onOpenShizuku: () -> Unit, onOptionalPermissions: () -> Unit,
                       onBattery: () -> Unit, onDefaults: () -> Unit, onAppSettings: () -> Unit,
                       onRefresh: () -> Unit, onClose: () -> Unit) {
    val bridge by ShizukuBridgeManager.connectionStatus.collectAsStateWithLifecycle()
    val ready = ShizukuBridgeManager.service() != null
    val next = when {
        !state.dialer -> "Request default phone app" to onDialer
        state.screeningAvailable && !state.screening -> "Request call screening role" to onScreening
        state.missingPermissions.isNotEmpty() -> "Request required permissions" to onPermissions
        !ready -> "Connect Shizuku" to onShizuku
        else -> "Finish setup" to onClose
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Handset setup", style = MaterialTheme.typography.headlineSmall)
        Text("Complete the steps in order. Android and Shizuku ask for your approval. You can leave and resume setup at any time.")
        Text("1. Default phone app: " + if (state.dialer) "Granted" else "Required")
        Text("2. Call screening: " + if (!state.screeningAvailable) "Unavailable on this device" else if (state.screening) "Granted" else "Required")
        Text("3. Required permissions: " + if (state.missingPermissions.isEmpty()) "Granted" else state.missingPermissions.joinToString())
        Text("4. Shizuku: $bridge")
        Text("5. Battery exemption (optional): " + if (state.batteryExempt) "Granted" else "Not granted")
        Button(onClick = next.second, modifier = Modifier.fillMaxWidth()) { Text(next.first) }
        if (message.isNotBlank()) Text(message)
        if (!ready) OutlinedButton(onClick = onOpenShizuku) { Text("Open Shizuku app") }
        if (state.missingOptionalPermissions.isNotEmpty()) {
            Text("Optional contacts / Bluetooth: " + state.missingOptionalPermissions.joinToString())
            OutlinedButton(onClick = onOptionalPermissions) { Text("Review optional permissions") }
        }
        if (!state.batteryExempt) OutlinedButton(onClick = onBattery) { Text("Review battery exemption") }
        OutlinedButton(onClick = onDefaults) { Text("Android default app settings") }
        OutlinedButton(onClick = onAppSettings) { Text("Android app permissions") }
        OutlinedButton(onClick = onRefresh) { Text("Refresh setup status") }
        Text("Setup does not enable automatic answering or verify cellular audio. Test live media separately with a consenting caller.")
        OutlinedButton(onClick = onClose) { Text("Return to OpenStudio") }
    }
}

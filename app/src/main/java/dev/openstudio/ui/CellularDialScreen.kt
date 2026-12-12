package dev.openstudio.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun CellularDialScreen(initialNumber: String = "") {
    val context = LocalContext.current
    var number by rememberSaveable(initialNumber) { mutableStateOf(initialNumber) }
    var status by remember { mutableStateOf("Calls use Android Telecom and your existing SIM. No PBX trunk or caller-ID substitution.") }

    fun place() {
        val target = number.trim().filterNot { it in " ()-" }
        if (!target.matches(Regex("[+]?[0-9]{1,15}"))) {
            status = "Enter a valid phone number."; return
        }
        val uri = Uri.fromParts("tel", target, null)
        try {
            val telecom = context.getSystemService(TelecomManager::class.java)
            if (telecom == null) { status = "Telecom unavailable."; return }
            if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                status = "Phone permissions required. Use the system dialer instead."; return
            }
            val accounts = telecom.callCapablePhoneAccounts.filter {
                telecom.getPhoneAccount(it)?.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) == true
            }
            val preferred = telecom.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL)
            val sim = preferred?.takeIf { it in accounts } ?: accounts.singleOrNull()
            if (sim == null) {
                status = "No unambiguous SIM selected. Choose a SIM in the system phone app."
                return
            }
            telecom.placeCall(uri, Bundle().apply {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim)
            })
            status = "Outgoing request handed to Android Telecom."
        } catch (e: Exception) { status = "Call request failed: ${e.javaClass.simpleName}" }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        status = if (result.values.all { it }) "Phone permissions granted. Press Call using SIM to dial."
            else "Phone permission denied. You can still use the system dialer."
    }
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        status = if (it.resultCode == android.app.Activity.RESULT_OK) "Bluetooth enabled." else "Bluetooth enable request declined or unavailable."
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Cellular dialer", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(number, { number = it }, label = { Text("Phone number") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true,
            modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE))
            } else place()
        }) { Text("Call using SIM") }
        OutlinedButton(onClick = {
            try {
                // Explicitly target the current system dialer when it is not OpenStudio.
                val telecom = context.getSystemService(TelecomManager::class.java)
                val pkg = telecom?.defaultDialerPackage
                if (pkg == null || pkg == context.packageName) {
                    status = "Use the system phone app directly for emergency calls and SIM selection."
                } else {
                    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).setPackage(pkg))
                }
            } catch (_: Exception) { status = "System dialer unavailable." }
        }) { Text("Open system dialer") }
        OutlinedButton(onClick = {
            try {
                enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (_: Exception) { status = "Allow Nearby devices permission, or enable Bluetooth in Settings." }
        }) { Text("Enable Bluetooth") }
        Text(status)
        Text("Incoming call automation remains unavailable until a supported duplex media endpoint is connected. Keep your existing default phone app for normal and emergency calls.")
    }
}

package dev.openstudio

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.openstudio.ui.CallLedgerScreen
import dev.openstudio.ui.FlowCanvasScreen
import dev.openstudio.ui.FrontDeskScreen
import dev.openstudio.ui.CellularDialScreen
import dev.openstudio.ui.OpenStudioTheme
import dev.openstudio.ui.SettingsAndRulesScreen

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 31) needed += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(needed.toTypedArray())
        setContent {
            OpenStudioTheme {
                var tab by rememberSaveable { mutableIntStateOf(if (intent?.action == Intent.ACTION_DIAL || intent?.data?.scheme == "tel") 1 else 0) }
                Scaffold(
                    containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background,
                    bottomBar = {
                        NavigationBar {
                            listOf("Desk", "Dial", "Rules", "Ledger", "Flow").forEachIndexed { index, label ->
                                NavigationBarItem(
                                    selected = tab == index,
                                    onClick = { tab = index },
                                    label = { Text(label) },
                                    icon = { Text(label.take(1)) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        when (tab) {
                            0 -> FrontDeskScreen()
                            1 -> CellularDialScreen(intent?.data?.schemeSpecificPart.orEmpty())
                            2 -> SettingsAndRulesScreen(
                                onCallScreening = { requestRole(RoleManager.ROLE_CALL_SCREENING) },
                                onDialer = { requestRole(RoleManager.ROLE_DIALER) },
                                onBattery = { requestBatteryExemption() },
                                onShizuku = { dev.openstudio.shizuku.ShizukuBridgeManager.requestPermission() },
                            )
                            3 -> CallLedgerScreen()
                            else -> FlowCanvasScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        dev.openstudio.shizuku.ShizukuBridgeManager.refresh()
    }

    private fun requestRole(role: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val manager = getSystemService(RoleManager::class.java) ?: return
        if (!manager.isRoleAvailable(role) || manager.isRoleHeld(role)) return
        startActivity(manager.createRequestRoleIntent(role))
    }

    private fun requestBatteryExemption() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        startActivity(intent)
    }
}

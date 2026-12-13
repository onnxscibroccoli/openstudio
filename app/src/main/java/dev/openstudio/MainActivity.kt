package dev.openstudio

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.openstudio.shizuku.ShizukuBridgeManager
import dev.openstudio.ui.*

class MainActivity : ComponentActivity() {
    private var tab by mutableIntStateOf(0)
    private var dialNumber by mutableStateOf("")
    private var setup by mutableStateOf(false)
    private var revision by mutableIntStateOf(0)
    private var message by mutableStateOf("")
    private var pendingRole: String? = null
    private val roleResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val role = pendingRole
        pendingRole = null
        revision++
        message = if (role != null && roleHeld(role)) "Role granted." else "Role not granted. Retry or open Android default app settings."
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        revision++
        message = if (missingPermissions().isEmpty()) "Required permissions granted." else "Some permissions remain missing. Retry or open app settings."
    }
    private val settingsResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        revision++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: 0
        setup = savedInstanceState?.getBoolean("setup") ?: false
        pendingRole = savedInstanceState?.getString("pendingRole")
        if (savedInstanceState == null) handleIntent(intent)
        else dialNumber = savedInstanceState.getString("dialNumber").orEmpty()
        setContent {
            OpenStudioTheme {
                Scaffold(
                    containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background,
                    bottomBar = {
                        NavigationBar {
                            listOf("Desk", "Dial", "Rules", "Ledger", "Flow").forEachIndexed { index, label ->
                                NavigationBarItem(
                                    selected = !setup && tab == index,
                                    onClick = { setup = false; tab = index },
                                    label = { Text(label) },
                                    icon = { Text(label.take(1)) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        if (setup) {
                            val snapshot = androidx.compose.runtime.remember(revision) {
                                SetupSnapshot(roleHeld(RoleManager.ROLE_DIALER),
                                    roleHeld(RoleManager.ROLE_CALL_SCREENING),
                                    Build.VERSION.SDK_INT >= 29 && getSystemService(RoleManager::class.java)?.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) == true,
                                    missingPermissions().map { it.substringAfterLast('.') },
                                    missingOptionalPermissions().map { it.substringAfterLast('.') },
                                    getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true)
                            }
                            HandsetSetupScreen(snapshot, message,
                                onDialer = { requestRole(RoleManager.ROLE_DIALER) },
                                onScreening = { requestRole(RoleManager.ROLE_CALL_SCREENING) },
                                onPermissions = { requestPermissionsForSetup() },
                                onShizuku = { ShizukuBridgeManager.requestPermission() },
                                onOpenShizuku = { openShizuku() },
                                onOptionalPermissions = { permissions.launch(missingOptionalPermissions().toTypedArray()) },
                                onBattery = { requestBatteryExemption() },
                                onDefaults = { openSettings(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) },
                                onAppSettings = { openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) },
                                onRefresh = { ShizukuBridgeManager.refresh(); revision++ },
                                onClose = { setup = false })
                        } else {
                            Button(onClick = { message = ""; revision++; setup = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
                                Text("Set up OpenStudio")
                            }
                            when (tab) {
                                0 -> FrontDeskScreen()
                                1 -> CellularDialScreen(dialNumber)
                                2 -> SettingsAndRulesScreen(
                                    onCallScreening = { setup = true; requestRole(RoleManager.ROLE_CALL_SCREENING) },
                                    onDialer = { setup = true; requestRole(RoleManager.ROLE_DIALER) },
                                    onBattery = { setup = true; requestBatteryExemption() },
                                    onShizuku = { setup = true; ShizukuBridgeManager.requestPermission() },
                                )
                                3 -> CallLedgerScreen()
                                else -> FlowCanvasScreen()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == "dev.openstudio.SHOW_CALL") {
            setup = false
            tab = 0
            return
        }
        if (intent?.action == Intent.ACTION_DIAL || intent?.data?.scheme == "tel") {
            setup = false
            tab = 1
            dialNumber = intent?.data?.schemeSpecificPart.orEmpty()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab)
        outState.putBoolean("setup", setup)
        outState.putString("pendingRole", pendingRole)
        outState.putString("dialNumber", dialNumber)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        ShizukuBridgeManager.refresh()
        revision++
    }

    private fun roleHeld(role: String): Boolean =
        if (Build.VERSION.SDK_INT >= 29) {
            getSystemService(RoleManager::class.java)?.let { it.isRoleAvailable(role) && it.isRoleHeld(role) } == true
        } else role == RoleManager.ROLE_DIALER &&
            getSystemService(TelecomManager::class.java)?.defaultDialerPackage == packageName

    private fun requestRole(role: String) {
        if (roleHeld(role)) { message = "Role already granted."; revision++; return }
        try {
            val intent = if (Build.VERSION.SDK_INT >= 29) {
                val manager = getSystemService(RoleManager::class.java)
                if (manager == null || !manager.isRoleAvailable(role)) {
                    message = "This Android device does not offer the requested role."; return
                }
                manager.createRequestRoleIntent(role)
            } else {
                if (role != RoleManager.ROLE_DIALER) { message = "Call screening role requires Android 10 or later."; return }
                Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
            }
            pendingRole = role
            roleResult.launch(intent)
        } catch (e: Exception) {
            pendingRole = null
            message = "Unable to open role request: ${e.javaClass.simpleName}. Use Android default app settings."
        }
    }

    private fun missingPermissions(): List<String> {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        return needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun missingOptionalPermissions(): List<String> {
        val needed = mutableListOf(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 31) needed += Manifest.permission.BLUETOOTH_CONNECT
        return needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun openShizuku() {
        val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (launch == null) message = "Shizuku is not installed or visible. Install it from the official source."
        else openSettings(launch)
    }

    private fun requestPermissionsForSetup() {
        val missing = missingPermissions()
        if (missing.isEmpty()) { message = "Required permissions already granted."; revision++ }
        else permissions.launch(missing.toTypedArray())
    }

    private fun openSettings(intent: Intent) {
        try { settingsResult.launch(intent) }
        catch (e: Exception) { message = "Settings unavailable: ${e.javaClass.simpleName}" }
    }

    private fun requestBatteryExemption() {
        openSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }
}

package dev.openstudio.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import dev.openstudio.bridge.IAudioBridgeService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

object ShizukuBridgeManager {
    private const val REQ = 26
    private val main = Handler(Looper.getMainLooper())
    private val mutableStatus = MutableStateFlow("Checking Shizuku…")
    val connectionStatus = mutableStatus.asStateFlow()
    @Volatile private var remote: IAudioBridgeService? = null
    private var installed = false
    private lateinit var args: Shizuku.UserServiceArgs
    private val timeout = Runnable { lifecycle.timedOut() }

    private val lifecycle: BridgeConnection = BridgeConnection(object : BridgeConnection.Backend {
        override fun alive() = Shizuku.pingBinder()
        override fun supported() = !Shizuku.isPreV11()
        override fun granted() = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        override fun deniedPermanently() = Shizuku.shouldShowRequestPermissionRationale()
        override fun requestPermission() = Shizuku.requestPermission(REQ)
        override fun bind() {
            main.postDelayed(timeout, 10_000)
            Shizuku.bindUserService(args, connection)
        }
        override fun unbind() {
            remote = null
            main.removeCallbacks(timeout)
            Shizuku.unbindUserService(args, connection, true)
        }
    }) { state, message ->
        if (state != BridgeConnection.State.READY) remote = null
        if (state != BridgeConnection.State.BINDING) main.removeCallbacks(timeout)
        mutableStatus.value = message
        Log.i("OpenStudioShizuku", "connection_state=$state")
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) = onMain {
            try {
                val service = IAudioBridgeService.Stub.asInterface(binder)
                if (service == null || binder?.pingBinder() != true) {
                    lifecycle.fail("Shizuku returned an unavailable service. Tap Connect Shizuku to retry.")
                } else {
                    val uid = service.serviceUid()
                    lifecycle.connected(uid)
                    if (lifecycle.state == BridgeConnection.State.READY) remote = service
                }
            } catch (e: Exception) {
                lifecycle.fail("Shizuku handshake failed (${e.javaClass.simpleName}). Tap Connect Shizuku to retry.")
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) = onMain { lifecycle.disconnected() }
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == REQ) onMain { lifecycle.permissionResult(result == PackageManager.PERMISSION_GRANTED) }
    }
    private val receivedListener = Shizuku.OnBinderReceivedListener { onMain { lifecycle.refresh() } }
    private val deadListener = Shizuku.OnBinderDeadListener { onMain { lifecycle.binderDied() } }

    fun install(context: Context) = onMain {
        if (!installed) {
            args = Shizuku.UserServiceArgs(ComponentName(context.applicationContext, PrivilegedAudioService::class.java))
                .tag("openstudio-audio-bridge")
                .daemon(false)
                .processNameSuffix("bridge")
                .debuggable(false)
                .version(4)
            Shizuku.addRequestPermissionResultListener(permissionListener)
            Shizuku.addBinderDeadListener(deadListener)
            installed = true
            Shizuku.addBinderReceivedListenerSticky(receivedListener)
        }
        lifecycle.refresh()
    }

    fun refresh() = onMain { if (installed) lifecycle.refresh() }
    fun requestPermission() = onMain { if (installed) lifecycle.requestPermission() }
    fun permissionReport(): String = try {
        if (!Shizuku.pingBinder()) "Shizuku is stopped."
        else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) "Authorize OpenStudio in Shizuku first."
        else {
            val names = listOf("CAPTURE_AUDIO_OUTPUT", "MODIFY_AUDIO_ROUTING", "MODIFY_PHONE_STATE", "BLUETOOTH_PRIVILEGED")
            val lines = names.map { name ->
                val granted = Shizuku.checkRemotePermission("android.permission.$name") == PackageManager.PERMISSION_GRANTED
                "$name: ${if (granted) "granted" else "not granted"}"
            }
            (listOf("Shizuku UID: ${Shizuku.getUid()}") + lines + "Permission results do not establish cellular media availability.").joinToString("\n")
        }
    } catch (e: Exception) {
        "Permission diagnostic unavailable (${e.javaClass.simpleName})."
    }

    fun status(): String = connectionStatus.value
    fun ping(): Boolean = Shizuku.pingBinder()
    fun service(): IAudioBridgeService? = remote?.takeIf { it.asBinder().isBinderAlive }

    // Retained for source compatibility. App-ops cannot grant signature permissions.
    fun allowCapture() = Unit
    // Route selection belongs to AudioManager/InCallService, not hidden AudioSystem calls.
    fun forceSco(enable: Boolean) = Unit

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }
}

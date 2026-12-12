package dev.openstudio.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import dev.openstudio.bridge.IAudioBridgeService
import rikka.shizuku.Shizuku

object ShizukuBridgeManager {
    @Volatile
    private var remote: IAudioBridgeService? = null

    @Volatile
    private var appContext: Context? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            remote = IAudioBridgeService.Stub.asInterface(binder)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            appContext?.let { bind(it) }
        }
    }

    fun install(context: Context) {
        appContext = context.applicationContext
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener)
            Shizuku.addBinderReceivedListenerSticky { bind(context.applicationContext) }
            Shizuku.addBinderDeadListener { remote = null }
        } catch (_: Throwable) {
            remote = null
        }
    }

    fun ping(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun service(): IAudioBridgeService? = remote

    fun status(): String = when {
        !ping() -> "Shizuku is not running. Pair Wireless debugging, then start Shizuku."
        remote == null -> "Shizuku is up. The audio bridge is not bound yet."
        else -> "Shizuku bridge is bound."
    }

    fun requestPermission() {
        try {
            if (ping() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQ)
            } else if (ping()) {
                appContext?.let { bind(it) }
            }
        } catch (_: Throwable) {
        }
    }

    fun allowCapture() {
        val context = appContext ?: return
        try {
            remote?.allowCapture(context.packageName)
        } catch (_: Throwable) {
        }
    }

    fun forceSco(enable: Boolean) {
        try {
            remote?.forceCommunicationRoute(if (enable) PrivilegedAudioService.FORCE_BT_SCO else PrivilegedAudioService.FORCE_NONE)
        } catch (_: Throwable) {
        }
    }

    private fun bind(context: Context) {
        try {
            if (!Shizuku.pingBinder()) return
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQ)
                return
            }
            val args = Shizuku.UserServiceArgs(ComponentName(context, PrivilegedAudioService::class.java))
                .daemon(false)
                .processNameSuffix("bridge")
                .debuggable(false)
                .version(1)
            Shizuku.bindUserService(args, connection)
        } catch (_: Throwable) {
            remote = null
        }
    }

    private const val REQ = 26
}

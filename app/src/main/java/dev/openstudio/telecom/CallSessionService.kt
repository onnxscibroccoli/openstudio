package dev.openstudio.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.openstudio.R
import dev.openstudio.frontdesk.LiveReceptionist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.app.PendingIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CallSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var activeSession: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = intent?.getStringExtra("session")
        if (!CallDirector.sessionMatches(session)) { stopSelf(startId); return START_NOT_STICKY }
        val live = CallDirector.live.value ?: run { stopSelf(startId); return START_NOT_STICKY }
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTICE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
            else startForeground(NOTICE_ID, notification)
        } catch (e: Exception) {
            CallDirector.diagnostic.value = "Foreground session denied: ${e.javaClass.simpleName}"
            CallDirector.sessionFinished(session!!, false)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (activeSession == session && job?.isActive == true) return START_NOT_STICKY
        job?.cancel()
        activeSession = session
        job = scope.launch {
            var success = false
            try {
                mediaLock.withLock {
                    val current = withContext(Dispatchers.Main) { CallDirector.sessionMatches(session) }
                    if (current) success = LiveReceptionist.run(this@CallSessionService, live, intent?.getBooleanExtra("screen", false) == true) {
                        CallDirector.diagnostic.value = it
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CallDirector.diagnostic.value = "Session failed: ${e.javaClass.simpleName}"
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    CallDirector.sessionFinished(session!!, success)
                    if (activeSession == session) {
                        activeSession = null
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun hasMic(): Boolean {
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, getString(R.string.channel_calls), NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(channel)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.session_title))
            .setContentText(getString(R.string.session_text))
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, dev.openstudio.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setOngoing(true)
            .build()
    }

    companion object {
        private val mediaLock = Mutex()
        private const val CHANNEL = "openstudio-calls"
        private const val NOTICE_ID = 42
    }
}

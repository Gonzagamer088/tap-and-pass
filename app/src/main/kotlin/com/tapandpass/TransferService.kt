package com.tapandpass

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.tapandpass.core.Phase
import java.text.NumberFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the connection alive with the screen off or the app in the background. */
class TransferService : Service() {
    private data class Summary(val connected: Boolean, val title: String, val percent: Int?, val busy: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            controller.disconnect()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val now = summarize(controller.state.value)
        try {
            ServiceCompat.startForeground(this, ID, notification(now), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            Log.w("TapAndPass", "No foreground service; the transfer goes on while the app is open", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (watching == null) watching = scope.launch {
            controller.state.map(::summarize).distinctUntilChanged().collect {
                if (it.connected) getSystemService(NotificationManager::class.java).notify(ID, notification(it)) else stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() = scope.cancel()

    private fun summarize(s: AppState): Summary {
        val connected = s.connection as? Connection.Connected
        val name = connected?.peerName?.ifBlank { null } ?: getString(R.string.other_phone)
        val p = s.phase
        return Summary(
            connected = connected != null,
            title = when (p) {
                is Phase.Transferring -> getString(if (p.outgoing) R.string.sending_title else R.string.receiving_title, name)
                is Phase.Incoming -> getString(R.string.incoming_title, name)
                else -> getString(R.string.connected_title, name)
            },
            percent = (p as? Phase.Transferring)?.let { if (it.totalBytes == 0L) 100 else (it.bytes * 100 / it.totalBytes).toInt() },
            busy = p is Phase.Preparing,
        )
    }

    private fun notification(s: Summary) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(s.title)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, PopupActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(0, getString(R.string.disconnect), PendingIntent.getService(this, 1, Intent(this, TransferService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))
        .apply {
            if (s.percent != null) setProgress(100, s.percent, false).setContentText(NumberFormat.getPercentInstance().format(s.percent / 100.0))
            else if (s.busy) setProgress(0, 0, true)
        }
        .build()

    companion object {
        private const val CHANNEL = "transfers"
        private const val ID = 1
        private const val ACTION_STOP = "com.tapandpass.DISCONNECT"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TransferService::class.java))
            } catch (e: IllegalStateException) {
                Log.w("TapAndPass", "Android does not allow starting the service now", e)
            }
        }
    }
}

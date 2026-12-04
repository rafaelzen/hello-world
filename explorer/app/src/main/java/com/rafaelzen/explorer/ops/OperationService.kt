package com.rafaelzen.explorer.ops

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.rafaelzen.explorer.MainActivity
import com.rafaelzen.explorer.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Serviço em primeiro plano que mostra o progresso e mantém o app vivo durante uma operação. */
class OperationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_operations),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(OperationRunner.progress.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (e: RuntimeException) {
            // O sistema recusou o primeiro plano; a operação segue enquanto o app estiver aberto.
            stopSelf()
            return START_NOT_STICKY
        }
        if (watcher == null) {
            watcher = scope.launch {
                OperationRunner.progress.collect { progress ->
                    if (progress == null) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        manager.notify(NOTIFICATION_ID, buildNotification(progress))
                        delay(500) // no máximo duas atualizações por segundo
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

    private fun buildNotification(progress: OperationRunner.Progress?): Notification {
        val title = getString(
            when (progress?.kind) {
                OperationRunner.Kind.MOVE -> R.string.op_moving
                OperationRunner.Kind.DELETE -> R.string.op_deleting
                else -> R.string.op_copying
            }
        )
        val total = progress?.total ?: 0
        val permille = if (total > 0) (progress!!.done * 1000 / total).toInt() else 0
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_folder)
            .setContentTitle(title)
            .setProgress(1000, permille, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "operations"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, OperationService::class.java))
            } catch (e: RuntimeException) {
                // Sem serviço a operação ainda roda, só não sobrevive ao app em segundo plano.
            }
        }
    }
}

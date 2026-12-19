package com.mykolaiv.energy

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.text.DateFormat
import java.util.Date
import kotlin.time.Duration.Companion.milliseconds

private const val TAG = "EnhancedScheduleService"

/** User-enabled monitoring. Android may stop this service, especially on HyperOS. */
class EnhancedScheduleService : Service() {
    private val settingsManager by lazy {
        SettingsManager(applicationContext)
    }

    private val checkState by lazy { MonitorCheckState(applicationContext) }

    private val scheduleRunner by lazy {
        ScheduleCheckRunner(applicationContext)
    }
    companion object {
        const val ACTION_START = "com.mykolaiv.energy.ENHANCED_START"
        const val ACTION_STOP = "com.mykolaiv.energy.ENHANCED_STOP"
        const val CHANNEL_ID = "ENERGY_MONITOR_STATUS"
        const val NOTIFICATION_ID = 73002
        private const val INTERVAL_MS = 3 * 60 * 1000L

        fun start(context: Context) {
            val intent = Intent(context, EnhancedScheduleService::class.java).setAction(ACTION_START)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, EnhancedScheduleService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitoringJob: Job? = null
    @Volatile private var lastStatus: String? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_enhanced_monitoring_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    @SuppressLint("RestrictedApi")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            updateForegroundNotification(lastStatus ?: getString(R.string.notification_enhanced_monitoring_waiting))
        } catch (e: Exception) {
            Log.e(TAG, "Cannot start foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitoringJob?.isActive != true) monitoringJob = scope.launch {
            while (isActive) {
                val startedAt = SystemClock.elapsedRealtime()
                try {
                    if (!settingsManager.enhancedCheck.first()) {
                        stopSelf()
                        break
                    }
                    val result = withTimeoutOrNull(120_000L.milliseconds) {
                        scheduleRunner.run(fromService = true)
                    }
                    if (result is androidx.work.ListenableWorker.Result.Success &&
                        result.outputData.getBoolean(ScheduleCheckRunner.NO_QUEUES, false)) {
                        updateForegroundNotification(getString(R.string.notification_monitor_no_queues))
                    } else {
                        updateLastCheckNotification(
                            success = result is androidx.work.ListenableWorker.Result.Success
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Schedule check failed", e)
                    try {
                        updateLastCheckNotification(success = false)
                    } catch (notificationError: Exception) {
                        Log.e(TAG, "Cannot update monitoring notification", notificationError)
                    }
                }
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                delay((INTERVAL_MS - elapsed).coerceAtLeast(0L).milliseconds)
            }
        }
        return START_STICKY
    }

    private fun updateLastCheckNotification(success: Boolean) {
        val dateTime = DateFormat.getDateTimeInstance(
            DateFormat.SHORT,
            DateFormat.MEDIUM
        ).format(Date())

        val status = if (success) {
            getString(R.string.notification_enhanced_monitoring_time, dateTime)
        } else {
            getString(R.string.notification_enhanced_monitoring_time_error, dateTime)
        }

        updateForegroundNotification(
            status = status,
            showLastSuccess = !success
        )
    }

    private val openMainActivityIntent by lazy {
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun updateForegroundNotification(
        status: String,
        showLastSuccess: Boolean = false
    ) {
        lastStatus = status

        val lastSuccessText = if (showLastSuccess) {
            val last = checkState.lastServiceSuccess

            if (last > 0L) {
                val formatted = DateFormat.getDateTimeInstance(
                    DateFormat.SHORT,
                    DateFormat.MEDIUM
                ).format(Date(last))

                getString(R.string.notification_monitor_last_success, formatted)
            } else {
                getString(R.string.notification_monitor_no_success)
            }
        } else {
            null
        }

        val notificationText = buildString {
            append(getString(R.string.notification_enhanced_monitoring_text))
            append('\n')
            append(status)

            lastSuccessText?.let {
                append('\n')
                append(it)
            }
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(
                getString(R.string.notification_enhanced_monitoring_title)
            )
            .setContentText(status)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(notificationText)
            )
            .setContentIntent(openMainActivityIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        monitoringJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

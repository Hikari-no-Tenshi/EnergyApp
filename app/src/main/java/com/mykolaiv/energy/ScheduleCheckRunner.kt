package com.mykolaiv.energy

import android.content.Context
import android.os.SystemClock
import androidx.work.workDataOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.util.Log
import androidx.work.ListenableWorker.Result
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import androidx.core.content.edit
import java.time.LocalDateTime
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CancellationException

private const val TAG = "ScheduleCheck"

class ScheduleCheckRunner(private val context: Context) {
    companion object {
        private val checkMutex = Mutex()
        private const val FRESH_MS = 5 * 60 * 1000L
        const val NO_QUEUES = "no_queues"
        private data class FreshCheck(val key: String, val elapsed: Long)
        // Accessed only while checkMutex is held; never restored after process death.
        private var lastServiceCheck: FreshCheck? = null
    }
    private val repository = ScheduleRepository(context)
    suspend fun run(fromService: Boolean = false): Result = checkMutex.withLock {
        Log.d(TAG, "doWork: Worker started")
        val settingsManager = SettingsManager(context)
        // Отримуємо вибрані користувачем ID черг (наприклад, "1.1", "2.2")
        val selectedIds = settingsManager.selectedQueueIds.first()
        Log.d(TAG, "doWork: selectedIds = $selectedIds")
        val alertMinutes = settingsManager.alertTime.first()

        val queueIds = selectedIds.mapNotNull { it.toIntOrNull() }.toSet()
        if (fromService) lastServiceCheck = null
        if (queueIds.isEmpty()) return@withLock Result.success(workDataOf(NO_QUEUES to true))

        val key = "${LocalDate.now()}|$alertMinutes|${queueIds.sorted().joinToString(",")}"
        val recent = lastServiceCheck
        if (!fromService && settingsManager.enhancedCheck.first() && recent != null &&
            recent.key == key && SystemClock.elapsedRealtime() - recent.elapsed in 0 until FRESH_MS) {
            Log.d(TAG, "Worker skipped: recent successful service check")
            return@withLock Result.success()
        }

        try {
            val scheduleState = repository.getScheduleState(queueIds)
            checkForScheduleChanges(queueIds, scheduleState.fingerprint)
            val upcomingOutages = scheduleState.outages

            upcomingOutages.forEach { outage ->
                val startTime = outage.time.start
                val outageDate = outage.date
                val queueId = outage.queueId
                val qName = outage.queueName

                val timeToNotify = isItTimeToSend(outageDate, startTime, alertMinutes)
                val alreadyDone = isAlreadyNotified(queueId.toString(), outageDate, startTime)

                if (timeToNotify && !alreadyDone) {
                    Log.d(TAG, "Planning notification qName = $qName outageDate = $outageDate startTime = $startTime")
                    scheduleOutageAlarm(
                        context, queueId, qName, outageDate, startTime, alertMinutes
                    )
                    markAsNotified(queueId.toString(), outageDate, startTime)
                }
            }

            cleanupOldNotifs()
            MonitorCheckState(context).recordSuccess(fromService)
            if (fromService) lastServiceCheck = FreshCheck(key, SystemClock.elapsedRealtime())
            return@withLock Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error in doWork", e)
            return@withLock Result.retry()
        }
    }

    private suspend fun checkForScheduleChanges(queueIds: Set<Int>, fingerprint: String) {
        val prefs = context.getSharedPreferences("schedule_change_prefs", Context.MODE_PRIVATE)
        val queueKey = queueIds.sorted().joinToString(",")
        val previousQueueKey = prefs.getString("queue_ids", null)
        val todayKey = LocalDate.now().toString()
        val previousDay = prefs.getString("day", null)
        val previousFingerprint = prefs.getString("fingerprint", null)

        // При першому запуску або зміні вибраних черг формуємо нову базову версію.
        if (previousQueueKey == queueKey && previousDay == todayKey && previousFingerprint != null && previousFingerprint != fingerprint) {
            showScheduleChangedNotification()
        }
        prefs.edit {
            putString("queue_ids", queueKey)
            putString("day", todayKey)
            putString("fingerprint", fingerprint)
        }
    }

    private suspend fun showScheduleChangedNotification() {
        val context = context
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return

        val notificationId = System.currentTimeMillis().toInt()
        val notificationVolume = SettingsManager(context).notificationVolume.first()
        val builder = NotificationCompat.Builder(context, "OUTAGE_NOTIFICATIONS").apply {
            setSmallIcon(android.R.drawable.ic_dialog_info)
            setContentTitle(context.getString(R.string.notification_change_title))
            setContentText(context.getString(R.string.notification_change_text))
            setPriority(NotificationCompat.PRIORITY_MAX)
            setCategory(NotificationCompat.CATEGORY_ALARM)
            setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            setAutoCancel(true)
            setVibrate(longArrayOf(1000, 1000, 1000))
            setContentIntent(NotificationSoundReceiver.openIntent(context, notificationId))
            setDeleteIntent(NotificationSoundReceiver.deleteIntent(context, notificationId))
        }

        if (postNotification(context, notificationId, builder.build())) {
            NotificationSoundController.play(
                context,
                notificationId,
                R.raw.notification_change,
                notificationVolume
            )
        }
    }

    private fun isItTimeToSend(outageDate: String, startTime: String, alertMinutes: Int): Boolean {
        return try {
            val now = LocalDateTime.now()
            val start = LocalDateTime.parse("${outageDate}T$startTime")
            val diff = java.time.Duration.between(now, start).toMinutes()

            // Вікно планування має бути більшим за час самого попередження.
            // Ми беремо alertMinutes і додаємо запас (наприклад, 150 хвилин),
            // щоб Worker міг запланувати сповіщення заздалегідь.
            // Але мінімально залишаємо 180, як ми домовлялися для нічних графіків.
            val planningWindow = maxOf(180, alertMinutes + 30)
            Log.d(TAG, "isItTimeToSend: planningWindow = $planningWindow")
            diff in 0..planningWindow
        } catch (e: Exception) {
            Log.e(TAG, "Error in isItTimeToSend", e)
            false
        }
    }

    private fun isAlreadyNotified(outageId: String, date: String, time: String): Boolean {
        val prefs = context.getSharedPreferences("notif_prefs", Context.MODE_PRIVATE)
        val key = "notif_${outageId}_${date}_${time}"
        return prefs.getBoolean(key, false)
    }

    private fun markAsNotified(outageId: String, date: String, time: String) {
        val prefs = context.getSharedPreferences("notif_prefs", Context.MODE_PRIVATE)
        val key = "notif_${outageId}_${date}_${time}"
        prefs.edit {
            putBoolean(key, true)
            apply()
        }
    }

    private fun cleanupOldNotifs() {
        val prefs = context.getSharedPreferences("notif_prefs", Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)

        prefs.edit {
            prefs.all.forEach { (key, _) ->
                try {
                    val parts = key.split("_")
                    if (parts.size >= 3) {
                        val dateStr = parts[2]
                        val recordDate = LocalDate.parse(dateStr)

                        if (recordDate.isBefore(yesterday)) {
                            remove(key)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error in cleanupOldNotifs", e)
                    // Ігноруємо ключі, що не відповідають формату дати
                }
            }
        }
    }
}
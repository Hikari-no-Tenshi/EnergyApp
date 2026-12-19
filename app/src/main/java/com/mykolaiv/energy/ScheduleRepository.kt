package com.mykolaiv.energy

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.security.MessageDigest
import androidx.core.content.edit

/** Дані про найближчий початок безперервного блоку відключення. */
data class UpcomingOutage(
    val queueId: Int,
    val queueName: String,
    val date: String,
    val time: TimeSeries
) {
    val startDateTime: LocalDateTime
        get() = LocalDateTime.parse("${date}T${time.start}")
}

/** Спільне отримання та обробка графіка для ScheduleWorker і AlarmReceiver. */
class ScheduleRepository(private val context: Context) {
    private val apiService = ApiService.create()
    private val gson = Gson()
    private val cache = context.applicationContext.getSharedPreferences(
        "outage_history_v1_${if (mock) "mock" else "live"}", Context.MODE_PRIVATE
    )

    private companion object {
        val cacheLock = Any()
        val outageTypes = setOf("PROBABLY_OFF", "OFF", "SURE_OFF")
    }

    private data class CachedSlot(
        val queueId: Int,
        val date: String,
        val time: TimeSeries
    )

    private data class CachedDay(val fetchedAt: Long, val slots: List<CachedSlot>)

    private fun readDay(key: String): CachedDay? = try {
        cache.getString(key, null)?.let { gson.fromJson(it, CachedDay::class.java) }
    } catch (e: Exception) {
        android.util.Log.w("ScheduleRepository", "Cannot read cached day $key", e)
        null
    }

    private fun mergeHistory(
        today: LocalDate,
        publishedDays: Set<String>,
        slots: List<CachedSlot>,
        fetchedAt: Long
    ): List<CachedSlot> = synchronized(cacheLock) {
        val yesterday = today.minusDays(1).toString()
        val tomorrow = today.plusDays(1).toString()
        val keep = setOf(yesterday, today.toString(), tomorrow)
        cache.edit {
            val byDay = slots.groupBy { it.date }
            for (day in publishedDays.intersect(keep)) {
                val previous = readDay(day)
                if (previous == null || fetchedAt >= previous.fetchedAt) {
                    // Replace the entire published day, including an empty schedule.
                    putString(day, gson.toJson(CachedDay(fetchedAt, byDay[day].orEmpty())))
                }
            }
            for (key in cache.all.keys) {
                if (key !in keep) remove(key)
            }
        }

        // Never substitute cached data for today's or tomorrow's live schedule.
        if (yesterday in publishedDays) slots
        else slots + readDay(yesterday)?.slots.orEmpty()
    }

    /** Підпис графіка: враховує лише сьогоднішні інтервали, а не лише майбутні початки. */
    data class ScheduleState(val outages: List<UpcomingOutage>, val fingerprint: String)

    suspend fun getScheduleState(
        queueIds: Set<Int>,
        from: LocalDateTime = LocalDateTime.now()
    ): ScheduleState {
        if (queueIds.isEmpty()) return ScheduleState(emptyList(), "")
        return loadSchedule(queueIds, from)
    }

    suspend fun getUpcomingOutages(
        queueIds: Set<Int>,
        from: LocalDateTime = LocalDateTime.now()
    ): List<UpcomingOutage> = getScheduleState(queueIds, from).outages

    private suspend fun loadSchedule(
        queueIds: Set<Int>,
        from: LocalDateTime = LocalDateTime.now()
    ): ScheduleState {
        if (queueIds.isEmpty()) return ScheduleState(emptyList(), "")

        val fetchedAt = System.currentTimeMillis()
        val activeOutageWrappers: List<ActiveOutage>
        val timesList: List<TimeSeries>
        val queuesList: List<Queue>

        if (!mock) {
            activeOutageWrappers = apiService.getActiveOutages()
            timesList = apiService.getTimeSeries()
            queuesList = apiService.getQueues()
        } else {
            activeOutageWrappers = Gson().fromJson(
                context.readAssetFile("active.json"),
                object : TypeToken<List<ActiveOutage>>() {}.type
            )
            timesList = Gson().fromJson(
                context.readAssetFile("time-series.json"),
                object : TypeToken<List<TimeSeries>>() {}.type
            )
            queuesList = Gson().fromJson(
                context.readAssetFile("3.json"),
                object : TypeToken<List<Queue>>() {}.type
            )
        }

        val timesMap = timesList.associateBy { it.id }
        val queuesMap = queuesList.associateBy { it.id }
        val today = from.toLocalDate()
        val tomorrow = today.plusDays(1)
        val yesterday = today.minusDays(1)

        val allItems = activeOutageWrappers.flatMap { wrapper ->
            val wrapperDate = wrapper.to ?: ""
            wrapper.series.map { item -> item.copy(dateTo = wrapperDate) }
        }

        val myOutages = allItems.filter { item ->
            val dateString = item.dateTo?.take(10) ?: ""
            if (dateString.isEmpty() || item.outageQueueId !in queueIds) {
                false
            } else {
                val date = LocalDate.parse(dateString)
                !date.isBefore(yesterday) && !date.isAfter(tomorrow)
            }
        }

        // Неповні дані API не повинні трактуватися як скасування відключень.
        require(myOutages.all { timesMap.containsKey(it.timeSeriesId) }) {
            "Missing time series for selected outages"
        }

        // Порівнюємо лише сьогоднішній графік. Завтрашні відключення
        // та попередні доступні дні залишаються в myOutages для об’єднання блоків, але не впливають
        // на сповіщення про зміни сьогоднішнього графіка.
        // Порядок відповіді API та службові ID не впливають на підпис.
        val canonical = myOutages.mapNotNull { item ->
            val date = item.dateTo?.take(10) ?: return@mapNotNull null
            if (date != today.toString() || item.type !in outageTypes) {
                return@mapNotNull null
            }
            val time = timesMap[item.timeSeriesId] ?: return@mapNotNull null
            "${item.outageQueueId}|$date|${time.start}|${time.end}|${item.type}"
        }.distinct().sorted().joinToString("\n")
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        val publishedDays = activeOutageWrappers.mapNotNull { wrapper ->
            wrapper.to?.take(10)?.takeIf { it.isNotBlank() }
        }.toSet()
        val liveSlots = allItems.mapNotNull { item ->
            val date = item.dateTo?.take(10) ?: return@mapNotNull null
            if (date !in setOf(yesterday.toString(), today.toString(), tomorrow.toString()) ||
                item.type !in outageTypes) return@mapNotNull null
            val time = requireNotNull(timesMap[item.timeSeriesId]) {
                "Missing time series ${item.timeSeriesId} for cache"
            }
            // Validate before saving the snapshot.
            LocalTime.parse(time.start)
            LocalTime.parse(time.end)
            CachedSlot(item.outageQueueId, date, time)
        }
        val upcoming = mergeHistory(today, publishedDays, liveSlots, fetchedAt)
            .filter { it.queueId in queueIds }
            .groupBy { it.queueId }
            .flatMap { (queueId, items) ->
                val sortedItems = items.sortedBy {
                    LocalDate.parse(it.date).atTime(LocalTime.parse(it.time.start))
                }

                findContinuousBlocks(sortedItems).mapNotNull { block ->
                    val outage = UpcomingOutage(
                        queueId = queueId,
                        queueName = queuesMap[queueId]?.name ?: "Черга $queueId",
                        date = block.date,
                        time = block.time
                    )
                    outage.takeIf { it.startDateTime.isAfter(from) }
                }
            }
            .sortedBy { it.startDateTime }
        return ScheduleState(upcoming, fingerprint)
    }

    suspend fun findNextOutage(
        queueId: Int,
        from: LocalDateTime = LocalDateTime.now()
    ): UpcomingOutage? = getUpcomingOutages(setOf(queueId), from).firstOrNull()

    private data class BlockInfo(val date: String, val time: TimeSeries)

    private fun findContinuousBlocks(
        items: List<CachedSlot>
    ): List<BlockInfo> {
        if (items.isEmpty()) return emptyList()

        val blockStarts = mutableListOf<BlockInfo>()
        var lastEnd: LocalDateTime? = null

        for ((_, date, time) in items) {
            val timeInfo = time
            val currentDate = LocalDate.parse(date)
            val start = currentDate.atTime(LocalTime.parse(timeInfo.start))
            val endTime = LocalTime.parse(timeInfo.end)
            var end = currentDate.atTime(endTime)
            if (!end.isAfter(start)) {
                end = end.plusDays(1)
            }

            val previousEnd = lastEnd
            if (previousEnd == null || start.isAfter(previousEnd)) {
                blockStarts.add(BlockInfo(currentDate.toString(), timeInfo))
            }

            // Keep the furthest end, including duplicate or overlapping slots.
            if (previousEnd == null || end.isAfter(previousEnd)) {
                lastEnd = end
            }
        }
        return blockStarts
    }
}

/** Єдина реалізація постановки Alarm для Worker та Receiver. */
fun scheduleOutageAlarm(
    context: Context,
    queueId: Int,
    queueName: String,
    outageDate: String,
    startTime: String,
    alertMinutes: Int
) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
    val triggerTime = LocalDateTime.parse("${outageDate}T$startTime")
        .minusMinutes(alertMinutes.toLong())
        .atZone(java.time.ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()
    val finalTriggerTime = maxOf(triggerTime, System.currentTimeMillis())

    val alarmIntent = android.content.Intent(context, AlarmReceiver::class.java).apply {
        putExtra("queue_id", queueId)
        putExtra("queue_name", queueName)
        putExtra("outage_date", outageDate)
        putExtra("start_time", startTime)
        putExtra("alert_minutes", alertMinutes)
    }
    val requestCode = ("${queueId}_${outageDate}_$startTime").hashCode()
    val pendingIntent = android.app.PendingIntent.getBroadcast(
        context,
        requestCode,
        alarmIntent,
        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
    )

    alarmManager.cancel(pendingIntent)
    try {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            !alarmManager.canScheduleExactAlarms()
        ) {
            alarmManager.setAndAllowWhileIdle(
                android.app.AlarmManager.RTC_WAKEUP, finalTriggerTime, pendingIntent
            )
        } else {
            alarmManager.setExactAndAllowWhileIdle(
                android.app.AlarmManager.RTC_WAKEUP, finalTriggerTime, pendingIntent
            )
        }
    } catch (e: SecurityException) {
        android.util.Log.e("ScheduleRepository", "Error in scheduleOutageAlarm", e)
        alarmManager.setAndAllowWhileIdle(
            android.app.AlarmManager.RTC_WAKEUP, finalTriggerTime, pendingIntent
        )
    }
}

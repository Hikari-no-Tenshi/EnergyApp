package com.mykolaiv.energy

import android.content.Context
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val TAG = "QueueScheduleCard"

@Composable
fun QueueScheduleCard(
    context: Context,
    queueName: String,
    intervals: List<Pair<OutageItem, TimeSeries>>,
    isSelectedDateToday: Boolean,
    currentTimeMillis: Long
) {
    val blocks = remember(intervals) {
        buildVisualBlocks(intervals)
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = stringResource(R.string.card_queue, queueName),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp
            )
        }

        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            blocks.forEach { block ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp)
                    ) {
                        val durationText = remember(
                            block,
                            isSelectedDateToday,
                            currentTimeMillis
                        ) {
                            getBlockDurationText(
                                context = context,
                                block = block,
                                isSelectedDateToday = isSelectedDateToday,
                                currentTimeMillis = currentTimeMillis
                            )
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "${block.start.take(5)} – ${block.end.take(5)}",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Text(
                                text = durationText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        block.segments.forEachIndexed { index, (item, time) ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 7.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }

                            val isCurrent = isSelectedDateToday &&
                                    isTimeCurrent(time.start, time.end)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isCurrent) {
                                            Modifier.border(
                                                1.dp,
                                                MaterialTheme.colorScheme.primary,
                                                RoundedCornerShape(6.dp)
                                            )
                                        } else Modifier
                                    )
                                    .padding(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .height(28.dp)
                                        .background(
                                            outageStatusColor(item.type),
                                            RoundedCornerShape(3.dp)
                                        )
                                )

                                Text(
                                    text = "${time.start.take(5)} – ${time.end.take(5)}",
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp),
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                Text(
                                    text = outageStatusText(context, item.type),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = getBestContrastColor(
                                        outageStatusColor(item.type),
                                        MaterialTheme.colorScheme.surface
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// Допоміжна функція часу
private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

fun isTimeCurrent(start: String, end: String): Boolean {
    return try {
        val now = LocalTime.now()
        val s = LocalTime.parse(start, timeFormatter)

        // Трактуємо "00:00:00" як кінець доби для коректного діапазону
        val e = if (end == "00:00:00") LocalTime.MAX else LocalTime.parse(end, timeFormatter)

        if (s.isBefore(e)) {
            // Використовуємо Range Check: оператор 'in' та діапазон 's..e'
            now in s..e
        } else {
            // Випадок переходу через північ (наприклад, з 23:00 до 01:00)
            now >= s || now <= e
        }
    } catch (e: Exception) {
        Log.e(TAG, "Error in isTimeCurrent", e)
        false
    }
}

fun getBestContrastColor(target: Color, background: Color): Color {
    val bg = background.toArgb()
    var current = target.toArgb()
    val isDark = ColorUtils.calculateLuminance(bg) < 0.5

    val step = 0.1f // крок зміни (10%)
    var amount = 0f

    // Поки контраст менше 4.5 і ми не змішали на 100%
    while (ColorUtils.calculateContrast(current, bg) < 4.5 && amount < 1f) {
        amount += step
        current = ColorUtils.blendARGB(
            target.toArgb(),
            if (isDark) android.graphics.Color.WHITE else android.graphics.Color.BLACK,
            amount
        )
    }
    return Color(current)
}

private data class VisualOutageBlock(
    val segments: List<Pair<OutageItem, TimeSeries>>
) {
    val start: String
        get() = segments.first().second.start

    val end: String
        get() = segments.last().second.end
}

/**
 * Об'єднує суміжні часові сегменти в один візуальний блок.
 * Статуси сегментів при цьому не змінюються.
 */
private fun buildVisualBlocks(
    intervals: List<Pair<OutageItem, TimeSeries>>
): List<VisualOutageBlock> {
    if (intervals.isEmpty()) return emptyList()

    val sorted = intervals.sortedBy { it.second.start }

    val result = mutableListOf<VisualOutageBlock>()
    var currentSegments = mutableListOf(sorted.first())

    for (i in 1 until sorted.size) {
        val previous = currentSegments.last()
        val next = sorted[i]

        val sameQueue =
            previous.first.outageQueueId == next.first.outageQueueId

        val continuous =
            previous.second.end == next.second.start

        if (sameQueue && continuous) {
            currentSegments.add(next)
        } else {
            result.add(VisualOutageBlock(currentSegments.toList()))
            currentSegments = mutableListOf(next)
        }
    }

    result.add(VisualOutageBlock(currentSegments.toList()))

    return result
}

private fun outageStatusColor(type: String): Color {
    return when (type) {
        "POSSIBLE_OUTAGE" -> Color(0xFFFFF9C4)
        "PROBABLY_OFF" -> Color(0xFFFFD740)
        "OFF", "SURE_OFF" -> Color(0xFFFF5252)
        else -> Color.Gray
    }
}

private fun outageStatusText(
    context: Context,
    type: String
): String {
    return when (type) {
        "POSSIBLE_OUTAGE" ->
            context.getString(R.string.possible_outage)

        "PROBABLY_OFF" ->
            context.getString(R.string.probably_off)

        "OFF", "SURE_OFF" ->
            context.getString(R.string.off)

        else -> ""
    }
}

private val outageDurationTypes = setOf(
    "OFF",
    "SURE_OFF",
    "PROBABLY_OFF"
)

private const val SECONDS_IN_DAY = 24 * 60 * 60

/**
 * Перетворює час HH:mm:ss на кількість секунд від початку доби.
 */
private fun timeToSeconds(value: String): Int {
    return LocalTime.parse(value, timeFormatter).toSecondOfDay()
}

/**
 * Тривалість одного інтервалу в секундах.
 * Коректно обробляє перехід через опівніч.
 */
private fun intervalDurationSeconds(time: TimeSeries): Int {
    val start = timeToSeconds(time.start)
    var end = timeToSeconds(time.end)

    if (end <= start) {
        end += SECONDS_IN_DAY
    }

    return end - start
}

/**
 * Скільки секунд минуло від початку блоку
 * до поточного часу.
 *
 * Підтримує блоки, які перетинають опівніч.
 */
private fun elapsedSecondsInBlock(
    block: VisualOutageBlock,
    now: LocalTime
): Int {
    val start = timeToSeconds(block.start)

    var elapsed = now.toSecondOfDay() - start

    if (elapsed < 0) {
        elapsed += SECONDS_IN_DAY
    }

    return elapsed
}

/**
 * Форматує кількість хвилин.
 */
private fun formatDuration(totalMinutes: Int): String {
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60

    return "$hours год. $minutes хв."
}

/**
 * Формує інформаційний текст для конкретного блоку.
 *
 * До загальної тривалості входять тільки:
 * OFF, SURE_OFF, PROBABLY_OFF.
 *
 * POSSIBLE_OUTAGE враховується лише при визначенні
 * меж візуального блоку та часу до його завершення.
 */
private fun getBlockDurationText(
    context: Context,
    block: VisualOutageBlock,
    isSelectedDateToday: Boolean,
    currentTimeMillis: Long
): String {

    // Відкидаємо POSSIBLE_OUTAGE при розрахунку
    // фактичної прогнозованої тривалості відключення.
    val outageSegments = block.segments.filter { (item, _) ->
        item.type in outageDurationTypes
    }

    // Якщо блок містить тільки POSSIBLE_OUTAGE.
    if (outageSegments.isEmpty()) {
        return context.getString(
            R.string.outage_duration_possible_only
        )
    }

    // Загальна тривалість тільки OFF / SURE_OFF / PROBABLY_OFF.
    val totalOutageSeconds = outageSegments.sumOf { (_, time) ->
        intervalDurationSeconds(time)
    }

    val totalOutageMinutes = totalOutageSeconds / 60

    // Для іншої дати показуємо загальну тривалість,
    // оскільки поточний час не повинен впливати на минулі
    // або майбутні дати.
    if (!isSelectedDateToday) {
        return context.getString(
            R.string.outage_duration_total,
            formatDuration(totalOutageMinutes)
        )
    }

    val now = Instant.ofEpochMilli(currentTimeMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()

    // Повна тривалість візуального блоку,
    // включаючи POSSIBLE_OUTAGE.
    val blockDurationSeconds = block.segments.sumOf { (_, time) ->
        intervalDurationSeconds(time)
    }

    val elapsedSeconds = elapsedSecondsInBlock(block, now)

    // Перевіряємо, чи поточний час перебуває всередині блоку.
    // Використовуємо напіввідкритий інтервал [початок, кінець).
    val isCurrentBlock = elapsedSeconds < blockDurationSeconds

    if (isCurrentBlock) {

        // Знаходимо час завершення останнього сегмента
        // зі статусом OFF / SURE_OFF / PROBABLY_OFF.
        //
        // Накопичуємо тривалість усіх сегментів від початку
        // блоку, включаючи POSSIBLE_OUTAGE між ними.
        var segmentEndOffset = 0
        var lastOutageEndOffset: Int? = null

        block.segments.forEach { (item, time) ->
            segmentEndOffset += intervalDurationSeconds(time)

            if (item.type in outageDurationTypes) {
                lastOutageEndOffset = segmentEndOffset
            }
        }

        val outageEnd = lastOutageEndOffset

        if (outageEnd != null) {
            val remainingSeconds = outageEnd - elapsedSeconds

            if (remainingSeconds > 0) {
                // Округлюємо в більшу сторону,
                // щоб не показувати менший час, ніж залишився.
                val remainingMinutes = (remainingSeconds + 59) / 60

                return context.getString(
                    R.string.outage_duration_remaining,
                    formatDuration(remainingMinutes)
                )
            }
        }

        // Візуальний блок ще триває, але останній
        // прогнозований період відключення вже завершився.
        return context.getString(
            R.string.outage_duration_finished
        )
    }

    // Поточний час поза блоком:
    // показуємо повну прогнозовану тривалість.
    return context.getString(
        R.string.outage_duration_total,
        formatDuration(totalOutageMinutes)
    )
}

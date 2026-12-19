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
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private const val TAG = "OutageCard"

@Composable
fun QueueScheduleCard(
    context: Context,
    queueName: String,
    intervals: List<Pair<OutageItem, TimeSeries>>,
    isSelectedDateToday: Boolean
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${block.start.take(5)} – ${block.end.take(5)}",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Text(
                                text = "${block.segments.sumOf { durationMinutes(it.second) } / 60} год. " +
                                        "${block.segments.sumOf { durationMinutes(it.second) } % 60} хв.",
                                fontSize = 12.sp,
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

private fun durationMinutes(time: TimeSeries): Int {
    fun toMinutes(value: String): Int {
        val parts = value.split(":")
        return parts[0].toInt() * 60 + parts[1].toInt()
    }

    val start = toMinutes(time.start)
    var end = toMinutes(time.end)

    if (end <= start) end += 24 * 60

    return end - start
}

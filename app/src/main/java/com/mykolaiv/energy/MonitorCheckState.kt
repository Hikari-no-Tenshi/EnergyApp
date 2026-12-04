package com.mykolaiv.energy

import android.content.Context
import androidx.core.content.edit

/** Persistent timestamps; not used as proof that the service is alive. */
class MonitorCheckState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "monitor_check_state", Context.MODE_PRIVATE
    )

    val lastServiceSuccess: Long get() = prefs.getLong("last_service_success", 0L)

    fun recordSuccess(fromService: Boolean) {
        if (!fromService) return
        prefs.edit {
            putLong("last_service_success", System.currentTimeMillis())
        }
    }
}

package com.mykolaiv.energy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "BootReceiver"

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "BOOT COMPLETED!")
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
                intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            setupBackgroundWork(context.applicationContext)
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (SettingsManager(context).enhancedCheck.first()) {
                        EnhancedScheduleService.start(context)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Enhanced monitoring boot start failed", e)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
package com.evdev.androidcontrol.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.evdev.androidcontrol.service.KeepAliveService
import com.evdev.androidcontrol.session.SessionManager

class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"

        fun shouldAutoStart(action: String?, autoStartOnBoot: Boolean, connectionsEnabled: Boolean): Boolean {
            val isMatchingAction = action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED
            return isMatchingAction && autoStartOnBoot && connectionsEnabled
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Log.i(TAG, "Received broadcast action: $action")
            val prefs = context.getSharedPreferences("prefs_control", Context.MODE_PRIVATE)
            val autoStart = prefs.getBoolean("auto_start_on_boot", true)
            val connectionsEnabled = prefs.getBoolean("connections_enabled", true)

            if (shouldAutoStart(action, autoStart, connectionsEnabled)) {
                Log.i(TAG, "Auto-starting remote control listener")
                val sessionManager = SessionManager.getInstance(context)
                KeepAliveService.startIfNeeded(context)
                if (!sessionManager.currentUserEmail.value.isNullOrBlank()) {
                    sessionManager.pollNow()
                }
                if (action == Intent.ACTION_BOOT_COMPLETED) {
                    sessionManager.checkAndPromptTcp5555AfterBoot()
                }
            } else {
                Log.i(TAG, "Auto-start skipped: autoStart=$autoStart, connectionsEnabled=$connectionsEnabled")
            }
        }
    }
}

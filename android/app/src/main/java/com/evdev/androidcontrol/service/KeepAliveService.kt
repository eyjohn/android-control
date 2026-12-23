package com.evdev.androidcontrol.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.evdev.androidcontrol.MainActivity
import com.evdev.androidcontrol.R
import com.evdev.androidcontrol.session.SessionManager

class KeepAliveService : Service() {

    companion object {
        const val OLD_CHANNEL_ID = "android_control_service_channel"
        const val CHANNEL_ID = "android_control_service_channel_v2"
        const val PAIRING_CHANNEL_ID = "android_control_pairing_channel"
        const val TCP_SETUP_CHANNEL_ID = "android_control_tcp_setup_channel"
        const val NOTIF_ID = 2001
        const val NOTIF_ID_RESUME = 2002
        const val NOTIF_ID_TCP_SETUP = 2003
        const val NOTIF_ID_PAIRING = 2004

        const val ACTION_DISCONNECT = "com.evdev.androidcontrol.action.DISCONNECT"
        const val ACTION_DISABLE_CONTROL = "com.evdev.androidcontrol.action.DISABLE_CONTROL"
        const val ACTION_PAIR_SUBMIT = "com.evdev.androidcontrol.action.PAIR_SUBMIT"
        const val KEY_PAIR_CODE = "key_pair_code"

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.deleteNotificationChannel(OLD_CHANNEL_ID)

                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Remote Control Service",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Status bar and controls for active WebRTC remote sessions"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
                manager?.createNotificationChannel(channel)

                val pairingChannel = NotificationChannel(
                    PAIRING_CHANNEL_ID,
                    "ADB Pairing Prompt",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "High-priority inline reply notification for one-time ADB pairing"
                    setShowBadge(true)
                    enableVibration(true)
                }
                manager?.createNotificationChannel(pairingChannel)

                val tcpSetupChannel = NotificationChannel(
                    TCP_SETUP_CHANNEL_ID,
                    "ADB TCP 5555 Setup",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Post-reboot prompt when TCP 5555 is not reachable"
                    setShowBadge(true)
                    enableVibration(true)
                }
                manager?.createNotificationChannel(tcpSetupChannel)
            }
        }

        fun showTapToResumeNotification(context: Context) {
            createNotificationChannel(context)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                3,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("Remote Control Paused")
                .setContentText("Background listening restricted. Tap to resume.")
                .setSmallIcon(R.drawable.ic_stat_remote_standby)
                .setColor(0xFFF59E0B.toInt())
                .setContentIntent(openPendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            manager.notify(NOTIF_ID_RESUME, notification)
        }

        fun showTcp5555SetupNotification(context: Context, promptText: String? = null) {
            createNotificationChannel(context)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                4,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val devOptionsIntent = Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            val devOptionsPending = PendingIntent.getActivity(
                context,
                5,
                devOptionsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val bodyText = promptText?.takeIf { it.isNotBlank() }
                ?: "TCP 5555 offline after restart. 1) Tap Dev Options → Wireless Debugging ON. 2) Open app → Switch 5555. 3) Turn Wireless Debugging OFF."

            val notification = NotificationCompat.Builder(context, TCP_SETUP_CHANNEL_ID)
                .setContentTitle("ADB TCP 5555 Offline")
                .setContentText(bodyText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
                .setSmallIcon(R.drawable.ic_stat_adb_warning)
                .setColor(0xFFF59E0B.toInt())
                .setContentIntent(openPendingIntent)
                .setGroup("adb_tcp_setup")
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                .addAction(0, "Dev Options", devOptionsPending)
                .addAction(0, "Open App", openPendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            manager.notify(NOTIF_ID_TCP_SETUP, notification)
            // Also reflect the (!) icon directly on the ongoing FGS status bar icon so
            // Android's auto-grouper cannot hide it behind a generic summary icon.
            manager.notify(NOTIF_ID, buildNotification(context, isConnected = false, mode = "", showWarning = true))
        }

        fun dismissTcp5555SetupNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(NOTIF_ID_TCP_SETUP)
            val sm = SessionManager.getInstance(context.applicationContext)
            manager?.notify(
                NOTIF_ID,
                buildNotification(context, isConnected = sm.isConnected.value, mode = sm.controlMode.value.name, showWarning = false)
            )
        }

        fun showPairingNotification(
            context: Context,
            statusText: String = "Open Wireless Debugging → Pair with code, then reply here.",
            detectedPort: Int? = null,
            includeReplyAction: Boolean = true
        ) {
            createNotificationChannel(context)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                7,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val fullText = if (detectedPort != null) {
                "Port $detectedPort detected. $statusText"
            } else {
                statusText
            }

            val builder = NotificationCompat.Builder(context, PAIRING_CHANNEL_ID)
                .setContentTitle("ADB Pairing")
                .setContentText(fullText)
                .setSmallIcon(R.drawable.ic_stat_adb_pairing)
                .setColor(0xFF3B82F6.toInt())
                .setContentIntent(openPendingIntent)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setGroup("adb_pairing")
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                .setOnlyAlertOnce(true)
                .setAutoCancel(!includeReplyAction)

            if (includeReplyAction) {
                val replyIntent = Intent(context, KeepAliveService::class.java).apply {
                    action = ACTION_PAIR_SUBMIT
                }
                val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val replyPendingIntent = PendingIntent.getService(context, 6, replyIntent, replyFlags)
                val remoteInput = androidx.core.app.RemoteInput.Builder(KEY_PAIR_CODE)
                    .setLabel("6-digit pairing code")
                    .build()
                val action = NotificationCompat.Action.Builder(
                    android.R.drawable.ic_menu_send,
                    "Enter Code",
                    replyPendingIntent
                )
                    .addRemoteInput(remoteInput)
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setShowsUserInterface(false)
                    .build()
                builder.addAction(action)
            }

            manager.notify(NOTIF_ID_PAIRING, builder.build())
        }

        fun dismissPairingNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(NOTIF_ID_PAIRING)
        }

        fun startIfNeeded(context: Context) {
            val prefs = context.getSharedPreferences("prefs_control", Context.MODE_PRIVATE)
            val enabled = prefs.getBoolean("connections_enabled", true)

            if (enabled) {
                val intent = Intent(context, KeepAliveService::class.java)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("KeepAliveService", "startForegroundService suppressed: ${e.message}")
                    showTapToResumeNotification(context)
                }
            }
        }

        fun updateNotification(context: Context, isConnected: Boolean, mode: String = "") {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.notify(NOTIF_ID, buildNotification(context, isConnected, mode))
        }

        fun stopIfRunning(context: Context) {
            val intent = Intent(context, KeepAliveService::class.java)
            context.stopService(intent)
        }

        fun buildNotification(context: Context, isConnected: Boolean, mode: String = "", showWarning: Boolean = false): Notification {
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val disconnectIntent = Intent(context, KeepAliveService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            val disconnectPending = PendingIntent.getService(
                context,
                1,
                disconnectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val disableIntent = Intent(context, KeepAliveService::class.java).apply {
                action = ACTION_DISABLE_CONTROL
            }
            val disablePending = PendingIntent.getService(
                context,
                2,
                disableIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = when {
                isConnected -> "Remote Control Active"
                showWarning -> "TCP 5555 Offline"
                else -> "DroidCtl Standby"
            }
            val text = when {
                isConnected -> {
                    val modeLabel = if (mode.isNotEmpty()) " ($mode)" else ""
                    "Connected via WebRTC$modeLabel"
                }
                showWarning -> "Tap to enable Wireless Debugging → Switch 5555"
                else -> "Listening for remote requests"
            }

            val iconRes = when {
                isConnected -> R.drawable.ic_stat_remote_connected
                showWarning -> R.drawable.ic_stat_adb_warning
                else -> R.drawable.ic_stat_remote_standby
            }
            val accentColor = when {
                isConnected -> 0xFF22C55E.toInt()
                showWarning -> 0xFFF59E0B.toInt()
                else -> 0xFF64748B.toInt()
            }

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSubText(if (isConnected) "Active" else "Standby")
                .setSmallIcon(iconRes)
                .setColor(accentColor)
                .setColorized(isConnected)
                .setContentIntent(openPendingIntent)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setShowWhen(false)

            if (isConnected) {
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Disconnect",
                    disconnectPending
                )
            }

            builder.addAction(
                android.R.drawable.ic_lock_power_off,
                "Stop Service",
                disablePending
            )

            return builder.build()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel(this)
        val manager = getSystemService(NotificationManager::class.java)
        manager?.cancel(NOTIF_ID_RESUME)
        try {
            val isConnected = SessionManager.getInstance(applicationContext).isConnected.value
            val mode = SessionManager.getInstance(applicationContext).controlMode.value.name
            val notification = buildNotification(this, isConnected, mode)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    startForeground(NOTIF_ID, notification, fgsType)
                } catch (e: Exception) {
                    val isStartNotAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            e is android.app.ForegroundServiceStartNotAllowedException
                    if (e is SecurityException || isStartNotAllowed) {
                        android.util.Log.w(
                            "KeepAliveService",
                            "Retrying startForeground with SPECIAL_USE only: ${e.message}"
                        )
                        startForeground(
                            NOTIF_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        )
                    } else {
                        throw e
                    }
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, 0)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("KeepAliveService", "startForeground failed: ${e.message}")
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = applicationContext.getSharedPreferences("prefs_control", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("connections_enabled", true)
        if (!enabled) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_DISCONNECT -> {
                SessionManager.getInstance(applicationContext).disconnectSession(clearApproval = true)
                updateNotification(this, isConnected = false)
            }
            ACTION_DISABLE_CONTROL -> {
                SessionManager.getInstance(applicationContext).setConnectionsEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAIR_SUBMIT -> {
                val raw = androidx.core.app.RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_PAIR_CODE)?.toString().orEmpty()
                val code = raw.filter(Char::isDigit)
                val sm = SessionManager.getInstance(applicationContext)
                showPairingNotification(this, statusText = "Pairing with code...", detectedPort = sm.adbPairingPort.value, includeReplyAction = true)
                sm.pairLocalAdb(port = null, code = code) { ok ->
                    if (ok) {
                        sm.stopPairingDiscovery()
                        showPairingNotification(
                            this,
                            statusText = "Paired! Tap here to return and hit Switch 5555.",
                            includeReplyAction = false
                        )
                    } else {
                        val err = sm.localAdbMessage.value ?: "Pairing failed — retry code."
                        showPairingNotification(
                            this,
                            statusText = err,
                            detectedPort = sm.adbPairingPort.value,
                            includeReplyAction = true
                        )
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

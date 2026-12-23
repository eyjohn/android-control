package com.evdev.androidcontrol

import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.evdev.androidcontrol.session.SessionManager
import com.evdev.androidcontrol.signaling.FirebaseSignalingClient
import com.evdev.androidcontrol.ui.AndroidControlTheme
import com.evdev.androidcontrol.ui.MainScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var sessionManager: SessionManager
    private var pendingConsentEmail: String? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            com.evdev.androidcontrol.service.KeepAliveService.startIfNeeded(applicationContext)
        }
    }

    private val accountPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val selectedEmail = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            if (!selectedEmail.isNullOrBlank()) {
                authenticateAndBind(selectedEmail)
            }
        }
    }

    private val consentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val email = pendingConsentEmail
        pendingConsentEmail = null
        if (result.resultCode == Activity.RESULT_OK && !email.isNullOrBlank()) {
            authenticateAndBind(email)
        } else {
            Toast.makeText(this, "Google sign-in authorization denied", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleLogin() {
        @Suppress("DEPRECATION")
        val intent = AccountManager.newChooseAccountIntent(
            null,
            null,
            arrayOf("com.google"),
            false,
            null,
            null,
            null,
            null
        )
        accountPickerLauncher.launch(intent)
    }

    private fun authenticateAndBind(email: String) {
        lifecycleScope.launch {
            when (val res = sessionManager.firebaseSignaling.authenticateAccount(email)) {
                is FirebaseSignalingClient.AuthResult.ConsentRequired -> {
                    pendingConsentEmail = res.email
                    consentLauncher.launch(res.intent)
                }
                is FirebaseSignalingClient.AuthResult.Success -> {
                    sessionManager.onAuthSuccess(res.email, res.firebaseToken)
                }
                is FirebaseSignalingClient.AuthResult.Error -> {
                    Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionManager = SessionManager.getInstance(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        com.evdev.androidcontrol.service.KeepAliveService.startIfNeeded(applicationContext)

        handleIntent(intent)

        setContent {
            AndroidControlTheme {
                val currentUserEmail by sessionManager.currentUserEmail.collectAsState()
                val isConnected by sessionManager.isConnected.collectAsState()
                val sessionStatus by sessionManager.sessionStatus.collectAsState()
                val isConnectionsEnabled by sessionManager.isConnectionsEnabled.collectAsState()
                val autoStartOnBoot by sessionManager.autoStartOnBoot.collectAsState()
                val promptTcp5555OnBoot by sessionManager.promptTcp5555OnBoot.collectAsState()
                val isBatteryOptimizationIgnored by sessionManager.isBatteryOptimizationIgnored.collectAsState()
                val controlMode by sessionManager.controlMode.collectAsState()
                val isUserModeOverride by sessionManager.isUserModeOverride.collectAsState()
                val isAdbReachable by sessionManager.isAdbReachable.collectAsState()
                val isDevOptionsEnabled by sessionManager.isDevOptionsEnabled.collectAsState()
                val isPort5555Open by sessionManager.isPort5555Open.collectAsState()
                val adbTransportState by sessionManager.adbTransportState.collectAsState()
                val isLocalAdbPaired by sessionManager.isLocalAdbPaired.collectAsState()
                val adbTlsPort by sessionManager.adbTlsPortFlow.collectAsState()
                val localAdbMessage by sessionManager.localAdbMessage.collectAsState()
                val isLocalAdbBusy by sessionManager.isLocalAdbBusy.collectAsState()
                val rxBytes by sessionManager.rxBytes.collectAsState()
                val txBytes by sessionManager.txBytes.collectAsState()

                MainScreen(
                    currentUserEmail = currentUserEmail,
                    isConnected = isConnected,
                    onLogin = { handleLogin() },
                    onLogout = { sessionManager.logout() },
                    isConnectionsEnabled = isConnectionsEnabled,
                    onToggleConnections = { sessionManager.setConnectionsEnabled(it) },
                    autoStartOnBoot = autoStartOnBoot,
                    onToggleAutoStart = { sessionManager.setAutoStartOnBoot(it) },
                    promptTcp5555OnBoot = promptTcp5555OnBoot,
                    onTogglePromptTcp5555OnBoot = { sessionManager.setPromptTcp5555OnBoot(it) },
                    isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                    onRequestIgnoreBatteryOptimization = {
                        try {
                            val reqIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            startActivity(reqIntent)
                        } catch (_: Exception) {
                            try {
                                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            } catch (_: Exception) {}
                        }
                    },
                    controlMode = controlMode,
                    onModeChange = { sessionManager.setControlMode(it, isManual = true) },
                    sessionStatus = sessionStatus,
                    isAdbReachable = isAdbReachable,
                    isDevOptionsEnabled = isDevOptionsEnabled,
                    isPort5555Open = isPort5555Open,
                    adbTransportState = adbTransportState,
                    isLocalAdbPaired = isLocalAdbPaired,
                    adbTlsPort = adbTlsPort,
                    localAdbMessage = localAdbMessage,
                    isLocalAdbBusy = isLocalAdbBusy,
                    onStartNotificationPairing = { sessionManager.startNotificationPairing() },
                    onSwitchToTcp5555 = { sessionManager.switchAdbToTcp5555() },
                    onResetLocalAdbPairing = { sessionManager.resetLocalAdbPairing() },
                    rxBytes = rxBytes,
                    txBytes = txBytes,
                    onDisconnect = { sessionManager.disconnectSession(clearApproval = true) },
                    isAutoDetected = !isUserModeOverride,
                    onResetAuto = { sessionManager.resetAutoMode() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        sessionManager.checkAdbStatus()
        sessionManager.checkBatteryOptimization()
        com.evdev.androidcontrol.service.KeepAliveService.startIfNeeded(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val uri: Uri? = intent?.data
        if (uri != null) {
            // S5 & R7: Deep link intents are wake triggers; immediately poll RTDB for pending offers
            sessionManager.pollNow()
        }
    }
}

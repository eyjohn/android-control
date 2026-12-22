package com.evdev.androidcontrol.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * Self-contained loopback ADB TLS pairing & TCP 5555 switcher.
 *
 * Uses libadb-android (SPAKE2 + TLS 1.3) to pair once with Android Wireless Debugging
 * and open the `tcpip:5555` ADB service on 127.0.0.1:<tls_port> after each reboot.
 * Requires no WRITE_SECURE_SETTINGS, no root, and no third-party apps.
 */
class LocalAdbManager private constructor(private val context: Context) : AbsAdbConnectionManager() {

    companion object {
        private const val TAG = "LocalAdbManager"
        private const val PREFS_NAME = "adb_local"
        private const val KEY_PAIRED = "is_paired"
        private const val PRIVATE_KEY_FILE = "adb_private_key.pk8"
        private const val CERT_FILE = "adb_cert.der"
        private const val PAIRING_SERVICE_TYPE = "_adb-tls-pairing._tcp"

        @Volatile
        private var INSTANCE: LocalAdbManager? = null

        fun getInstance(context: Context): LocalAdbManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LocalAdbManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var mPrivateKey: PrivateKey
    private var mCertificate: Certificate
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var pairingServiceCallback: Any? = null

    init {
        setApi(Build.VERSION.SDK_INT)
        val (privKey, cert) = loadOrGenerateCredentials()
        mPrivateKey = privKey
        mCertificate = cert
    }

    override fun getPrivateKey(): PrivateKey = mPrivateKey

    override fun getCertificate(): Certificate = mCertificate

    override fun getDeviceName(): String = "android-control"

    fun isPaired(): Boolean = prefs.getBoolean(KEY_PAIRED, false)

    fun clearPairing() {
        prefs.edit().putBoolean(KEY_PAIRED, false).apply()
    }

    private fun loadOrGenerateCredentials(): Pair<PrivateKey, Certificate> {
        val privFile = File(context.filesDir, PRIVATE_KEY_FILE)
        val certFile = File(context.filesDir, CERT_FILE)

        if (privFile.exists() && certFile.exists()) {
            try {
                val kf = KeyFactory.getInstance("RSA")
                val privKey = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val cf = CertificateFactory.getInstance("X.509")
                val cert = certFile.inputStream().use { cf.generateCertificate(it) }
                return privKey to cert
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load saved ADB credentials, regenerating: ${e.message}")
            }
        }

        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L)
        val notAfter = Date(now + 10L * 365L * 86_400_000L) // 10 years
        val subject = X500Name("CN=android-control")
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val cert = JcaX509CertificateConverter().getCertificate(certBuilder.build(signer))

        try {
            privFile.writeBytes(keyPair.private.encoded)
            certFile.writeBytes(cert.encoded)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist ADB credentials: ${e.message}")
        }

        return keyPair.private to cert
    }

    suspend fun pairDevice(port: Int, code: String, host: String = "127.0.0.1"): Result<Unit> =
        withContext(Dispatchers.IO) {
            val cleanCode = code.trim()
            if (port <= 0) {
                return@withContext Result.failure(IllegalArgumentException("Pairing port not found. Open 'Pair device with pairing code' in Dev Options."))
            }
            if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
                return@withContext Result.failure(IllegalArgumentException("Enter the 6-digit pairing code."))
            }
            try {
                Log.i(TAG, "Pairing loopback ADB at $host:$port...")
                val ok = pair(host, port, cleanCode)
                if (ok) {
                    prefs.edit().putBoolean(KEY_PAIRED, true).apply()
                    Log.i(TAG, "Loopback ADB pairing succeeded")
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException("Pairing failed. Check code/port and try again."))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Pairing error: ${e.message}", e)
                Result.failure(e)
            }
        }

    suspend fun switchToTcp5555(tlsPort: Int, host: String = "127.0.0.1"): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isPaired()) {
                return@withContext Result.failure(IllegalStateException("Not paired yet. Pair once first."))
            }
            try {
                val connected = if (tlsPort > 0) {
                    Log.i(TAG, "Connecting loopback ADB TLS at $host:$tlsPort...")
                    connect(host, tlsPort)
                } else {
                    Log.i(TAG, "Auto-connecting loopback ADB TLS...")
                    autoConnect(context, 5000)
                }

                if (!connected) {
                    return@withContext Result.failure(IllegalStateException("Could not connect to Wireless Debugging. Make sure it is turned on."))
                }

                val stream = openStream("tcpip:5555")
                try {
                    val buf = ByteArray(256)
                    val read = try {
                        stream.openInputStream().read(buf)
                    } catch (_: Exception) {
                        -1
                    }
                    val resp = if (read > 0) String(buf, 0, read).trim() else ""
                    Log.i(TAG, "tcpip:5555 response: '$resp'")
                } finally {
                    try { stream.close() } catch (_: Exception) {}
                    try { disconnect() } catch (_: Exception) {}
                }

                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(TAG, "switchToTcp5555 error: ${e.message}", e)
                try { disconnect() } catch (_: Exception) {}
                Result.failure(e)
            }
        }

    fun startPairingDiscovery(onPortFound: (Int) -> Unit) {
        if (pairingDiscoveryListener != null) return
        try {
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        try {
                            val cb = object : NsdManager.ServiceInfoCallback {
                                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                                override fun onServiceUpdated(info: NsdServiceInfo) {
                                    if (info.port > 0) {
                                        Log.i(TAG, "Discovered ADB pairing port: ${info.port}")
                                        onPortFound(info.port)
                                    }
                                }
                                override fun onServiceLost() {}
                                override fun onServiceInfoCallbackUnregistered() {}
                            }
                            pairingServiceCallback = cb
                            nsdManager.registerServiceInfoCallback(service, context.mainExecutor, cb)
                        } catch (e: Exception) {
                            Log.w(TAG, "Pairing serviceInfoCallback failed: ${e.message}")
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                                if (serviceInfo.port > 0) {
                                    onPortFound(serviceInfo.port)
                                }
                            }
                        })
                    }
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { pairingDiscoveryListener = null }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { pairingDiscoveryListener = null }
            }
            pairingDiscoveryListener = listener
            nsdManager.discoverServices(PAIRING_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "startPairingDiscovery error: ${e.message}")
        }
    }

    fun stopPairingDiscovery() {
        val listener = pairingDiscoveryListener ?: return
        pairingDiscoveryListener = null
        try {
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                (pairingServiceCallback as? NsdManager.ServiceInfoCallback)?.let {
                    try { nsdManager.unregisterServiceInfoCallback(it) } catch (_: Exception) {}
                }
                pairingServiceCallback = null
            }
            nsdManager.stopServiceDiscovery(listener)
        } catch (_: Exception) {}
    }
}

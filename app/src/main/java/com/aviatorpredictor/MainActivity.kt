package com.aviatorpredictor

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Dialog
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.location.Location
import android.location.LocationManager
import org.json.JSONObject
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import android.telephony.TelephonyManager
import android.util.Rational
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.io.FileOutputStream
import java.util.Locale
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private var lastBack = 0L

    // ---- UI state (persisted so it is applied before the web page has loaded) ----
    private val ui by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private fun currentLang(): String = ui.getString("appLanguage", "en") ?: "en"
    private fun ns(): NativeLocaleStrings = NativeStrings.forLang(currentLang())
    private var fullscreenOn = false
    private var pipAuto = true
    private var pipAspect = "9:16"
    private var pipRequested = false
    private var pipTransition = false
    private var pendingPipOnSiteLaunch = false
    // Reconstructed PiP engine: WebView stays frozen at its full-phone size and is FIT-scaled
    // and centered natively using pure translation/scale + clipBounds (zero relayout, zero crop,
    // zero tile tearing on pinch/drag).
    private var pipFrozen = false
    private var pipExiting = false
    private var pipFrozenW = 0
    private var pipFrozenH = 0
    private var pipFrozenContentH = 0
    private var pipContentHpx = 0
    private var lastFullW = 0
    private var lastFullH = 0
    private var externalUiAt = 0L
    private var themeTop = Color.parseColor("#021a08")
    private var themeMid = Color.parseColor("#041004")
    private var themeBottom = Color.parseColor("#010802")

    private var windowLockTimeout = 0
    private var lastKeyboardCssPx = 0
    private var safeTopCss = 0f
    private var safeRightCss = 0f
    private var safeBottomCss = 0f
    private var safeLeftCss = 0f
    private var nonPipSafeTopCss = 0f
    private var nonPipSafeRightCss = 0f
    private var nonPipSafeBottomCss = 0f
    private var nonPipSafeLeftCss = 0f
    private var lastPushedSafeInsetsKey = ""
    private var lastPipSourceBoundsKey = ""
    private var pausedAt = 0L
    private var launchingAuth = false
    private var externalUi = false // permission dialog / save dialog / settings page: not "leaving the app"
    private var lastNetPush = 0L
    private var lastNetKey = ""
    // Real internet check: Android can keep reporting a network as "validated" for a long time after the internet is gone,
    // so a tiny HTTPS probe (HTTP 204) decides ONLINE / OFFLINE while a network is attached.
    @Volatile private var probeKnown = false
    @Volatile private var probeOk = false
    private val probeExec = Executors.newSingleThreadExecutor()
    @Volatile private var probeRunning = false
    private val probeLoop = object : Runnable {
        override fun run() {
            runConnectivityProbe()
            handler.postDelayed(this, 5000)
        }
    }
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsCurrentVoice = ""          // voice name currently applied to the engine ("" = engine default)
    private var ttsOpenedSettings = false     // user went to Android's speech settings: re-scan voices on return
    private class PendingSpeech(val text: String, val voice: String, val pitch: Float, val rate: Float, val flush: Boolean, val volume: Float, val at: Long, val guide: String = "")
    private val ttsPending = ArrayList<PendingSpeech>()
    private val ttsPrefs by lazy { getSharedPreferences("voice", MODE_PRIVATE) }
    private val firstRunPermissionPrefs by lazy { getSharedPreferences("first_run_permissions", MODE_PRIVATE) }
    private var initialPermissionFlowActive = false
    private var keepSplashScreen = true
    private val initialPermissionRunnable = Runnable { beginInitialPermissionFlow() }
    private val handler = Handler(Looper.getMainLooper())
    private val pipTransitionTimeoutRunnable = Runnable {
        pipTransition = false
        if (!isInPip()) {
            pipRequested = false
            if (pipFrozen && !pipExiting) unfreezeFromPip()
            js("window.onPipChanged && window.onPipChanged(false)")
        }
    }
    private val unfreezeRunnable = Runnable { if (!isInPip()) unfreezeFromPip() }
    private val pipSyncRunnable = Runnable {
        syncPipUiState()
    }
    private fun syncPipUiState() {
        if (isFinishing || isDestroyed) return
        if (isInPip()) {
            if (!pipFrozen) freezeForPip()
            applyPipTransform()
            js("if(!document.body.classList.contains('pipmode')){window.onPipChanged&&window.onPipChanged(true);}")
        } else {
            js("window.onPipChanged && window.onPipChanged(false); window.refreshPipStatusUI && window.refreshPipStatusUI();")
        }
    }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var pdfDialog: Dialog? = null
    private val supportAiResponder by lazy { SupportAiResponder() }
    private var aiSupportJob: Job? = null
    private var activeAiRequestId: String = ""
    private fun doubleExitEnabled() = getSharedPreferences("protection", MODE_PRIVATE).getBoolean("doubleExit", true)

    // ---- Notification permission + file export launchers (must be registered before STARTED) ----
    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            js("window.onNativeNotifPermission && window.onNativeNotifPermission($granted)")
            if (initialPermissionFlowActive) completeInitialPermissionFlow()
        }
    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                result[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasLocationPermission()
            js("window.onNativeLocationPermission && window.onNativeLocationPermission($granted)")
            if (granted) requestFreshLocation()
            if (initialPermissionFlowActive) requestInitialNotificationPermission()
        }
    private var pendingExport: String? = null
    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            val text = pendingExport
            pendingExport = null
            var ok = false
            if (uri != null && text != null) {
                try {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ok = true
                } catch (_: Exception) { ok = false }
            }
            val cancelled = uri == null
            js("window.onNativeExport && window.onNativeExport($ok,$cancelled)")
        }
    private val exportPdfLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            var ok = false
            if (uri != null) {
                try {
                    val pdfFile = ensureGuidePdfFile()
                    contentResolver.openOutputStream(uri, "w")?.use { out ->
                        pdfFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    ok = true
                } catch (_: Exception) { ok = false }
            }
            val cancelled = uri == null
            js("window.onNativePdfExport && window.onNativePdfExport($ok,$cancelled)")
        }
    private var pendingJsonExport: String? = null
    private val exportJsonLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            val text = pendingJsonExport
            pendingJsonExport = null
            var ok = false
            if (uri != null && text != null) {
                try {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ok = true
                } catch (_: Exception) { ok = false }
            }
            val cancelled = uri == null
            js("window.onNativeJsonExport && window.onNativeJsonExport($ok,$cancelled)")
        }
    private val deviceAuthLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            launchingAuth = false
            updatePipParams()
            if (::webView.isInitialized) {
                webView.evaluateJavascript("window.onNativeAuthResult && window.onNativeAuthResult(${result.resultCode == RESULT_OK},'result')", null)
            }
        }

    inner class AppBridge {
        // HMAC-SHA-256 with a secret key that lives only in the Android Keystore (never exposed to JavaScript).
        @JavascriptInterface fun hmacSha256(data: String): String = try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val alias = "aviatorpredictor_hmac_rngv12"
            if (!ks.containsAlias(alias)) {
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
                kg.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build())
                kg.generateKey()
            }
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(ks.getKey(alias, null) as javax.crypto.SecretKey)
            mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) { "" }
        @JavascriptInterface fun authenticateDevice() { runOnUiThread { launchDeviceAuth() } }
        @JavascriptInterface fun notifyLockTimeout(minutes: Int) {
            runOnUiThread {
                windowLockTimeout = minutes.coerceIn(0, 30)
                getSharedPreferences("protection", MODE_PRIVATE).edit().putInt("lockTimeout", windowLockTimeout).apply()
            }
        }
        @JavascriptInterface fun speak(message: String) { speakWith(message, "", 0.55, 0.85, true) }
        @JavascriptInterface fun speakWithVolume(message: String, voiceName: String, pitch: Double, rate: Double, flush: Boolean, volume: Double) {
            val req = PendingSpeech(message, voiceName, pitch.toFloat(), rate.toFloat(), flush, volume.toFloat().coerceIn(0.1f, 1f), System.currentTimeMillis())
            runOnUiThread { speakNow(req) }
        }
        // Guide read-aloud: chunk ranges are reported back to the page (onGuideSpeech) so the text can be highlighted word by word.
        @JavascriptInterface fun speakGuide(message: String, voiceName: String, pitch: Double, rate: Double, volume: Double, token: String) {
            val req = PendingSpeech(message, voiceName, pitch.toFloat(), rate.toFloat(), true, volume.toFloat().coerceIn(0.1f, 1f), System.currentTimeMillis(), token.filter { it.isLetterOrDigit() })
            runOnUiThread { speakNow(req) }
        }
        @JavascriptInterface fun stopSpeaking() { runOnUiThread { ttsPending.clear(); try { tts?.stop() } catch (_: Exception) {} } }
        // flush = true interrupts whatever is being said (live signals); false queues behind it.
        @JavascriptInterface fun speakWith(message: String, voiceName: String, pitch: Double, rate: Double, flush: Boolean) {
            val req = PendingSpeech(message, voiceName, pitch.toFloat(), rate.toFloat(), flush, 1f, System.currentTimeMillis())
            runOnUiThread { speakNow(req) }
        }
        @JavascriptInterface fun getVoicesJson(): String = buildVoicesJson()
        @JavascriptInterface fun getEnginesJson(): String = buildEnginesJson()
        @JavascriptInterface fun setEngine(pkg: String) {
            runOnUiThread {
                ttsPrefs.edit().putString("engine", pkg).apply()
                initTts(pkg)
            }
        }
        @JavascriptInterface fun openTtsSettings() {
            runOnUiThread {
                setExternalUi(true)
                ttsOpenedSettings = true
                try {
                    startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                } catch (_: Exception) {
                    try { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    catch (_: Exception) { setExternalUi(false); ttsOpenedSettings = false }
                }
            }
        }
        @JavascriptInterface fun isTtsReady(): Boolean = ttsReady
        @JavascriptInterface fun setAppLanguage(code: String) {
            val clean = code.trim().lowercase(Locale.ROOT)
            ui.edit().putString("appLanguage", clean).apply()
        }
        @JavascriptInterface fun isLanguageTtsAvailable(code: String): Boolean {
            val t = tts ?: return false
            if (!ttsReady) return false
            val target = code.trim().lowercase(Locale.ROOT)
            return try {
                t.voices?.any { v ->
                    val feats = v.features ?: emptySet<String>()
                    !feats.contains("notInstalled") && v.locale.language.lowercase(Locale.ROOT) == target
                } ?: false
            } catch (_: Exception) { false }
        }
        @JavascriptInterface fun isOnline(): Boolean = isNetworkOnline()
        @JavascriptInterface fun getNetworkBars(): Int = getNetworkStrengthBars()
        @JavascriptInterface fun getNetworkType(): String = this@MainActivity.getNetworkType()
        @JavascriptInterface fun getNetworkProvider(): String = this@MainActivity.getNetworkProvider(this@MainActivity.getNetworkType())
        @JavascriptInterface fun openFieldGuidePdf() { runOnUiThread { showFieldGuidePdfDialog() } }
        @JavascriptInterface fun exportFieldGuidePdf() {
            runOnUiThread {
                try { setExternalUi(true); exportPdfLauncher.launch("Aviator_Predictor_Field_Guide.pdf") }
                catch (_: Exception) { setExternalUi(false); js("window.onNativePdfExport && window.onNativePdfExport(false,false)") }
            }
        }
        @JavascriptInterface fun onLaunchSplashFinished() {
            runOnUiThread {
                handler.removeCallbacks(initialPermissionRunnable)
                handler.postDelayed(initialPermissionRunnable, 350)
            }
        }
        @JavascriptInterface fun setDoubleExit(enabled: Boolean) {
            getSharedPreferences("protection", MODE_PRIVATE).edit().putBoolean("doubleExit", enabled).apply()
        }

        // ---- Keep display awake when the user's Always-On setting is enabled ----
        @JavascriptInterface fun setAlwaysOnDisplay(enabled: Boolean) {
            runOnUiThread {
                ui.edit().putBoolean("alwaysOnDisplay", enabled).apply()
                if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        // ---- Full screen ----
        @JavascriptInterface fun setFullscreen(enabled: Boolean) {
            runOnUiThread {
                fullscreenOn = enabled
                ui.edit().putBoolean("fullscreen", enabled).apply()
                applySystemBars()
            }
        }

        // ---- Picture-in-Picture ----
        @JavascriptInterface fun isPipSupported(): Boolean = pipSupported()
        @JavascriptInterface fun getPipStatus(): String = pipStatusJson()
        @JavascriptInterface fun enterPip() { runOnUiThread { enterPipNow() } }
        @JavascriptInterface fun openPipSettings() { runOnUiThread { openAppPipSettings() } }
        @JavascriptInterface fun setPipAutoEnter(enabled: Boolean) {
            setPipAutoEnterInternal(enabled, silent = false)
        }
        @JavascriptInterface fun setPipAutoEnterSilent(enabled: Boolean) {
            setPipAutoEnterInternal(enabled, silent = true)
        }
        @JavascriptInterface fun setPipAspectRatio(mode: String) {
            runOnUiThread {
                val clean = normalizePipAspect(mode)
                pipAspect = clean
                ui.edit().putString("pipAspect", clean).apply()
                lastPipSourceBoundsKey = ""
                updatePipParams()
                js("window.refreshPipStatusUI && window.refreshPipStatusUI()")
            }
        }
        @JavascriptInterface fun reportPipContentHeight(cssHeight: Double) {
            runOnUiThread {
                if (isInPip() || pipFrozen) return@runOnUiThread
                val density = resources.displayMetrics.density.coerceAtLeast(1f)
                val px = (cssHeight * density).toInt()
                val maxH = if (lastFullH > 0) lastFullH else if (::root.isInitialized) root.height else 0
                if (px > 200 && maxH > 0) {
                    val clamped = px.coerceIn((maxH * 0.45f).toInt(), maxH)
                    if (kotlin.math.abs(clamped - pipContentHpx) > 12) {
                        pipContentHpx = clamped
                        lastPipSourceBoundsKey = ""
                        updatePipParams()
                    }
                }
            }
        }

        // ---- App information and Android permissions ----
        @JavascriptInterface fun getPermissionStatus(): String = permissionStatusJson()
        @JavascriptInterface fun requestLocationPermission() {
            runOnUiThread {
                if (hasLocationPermission()) {
                    js("window.onNativeLocationPermission && window.onNativeLocationPermission(true)")
                    requestFreshLocation()
                } else {
                    setExternalUi(true)
                    try {
                        locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    } catch (_: Exception) {
                        setExternalUi(false)
                        js("window.onNativeLocationPermission && window.onNativeLocationPermission(false)")
                    }
                }
            }
        }
        @JavascriptInterface fun getCurrentLocation(): String = locationJson()
        @JavascriptInterface fun openAppInfoSettings() {
            runOnUiThread {
                try {
                    setExternalUi(true)
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) { setExternalUi(false) }
            }
        }
        @JavascriptInterface fun openNotificationSettings() {
            runOnUiThread { openAppNotificationSettings() }
        }

        // ---- Notifications ----
        @JavascriptInterface fun hasNotificationPermission(): Boolean = notifAllowed()
        @JavascriptInterface fun requestNotificationPermission() {
            runOnUiThread {
                if (notifAllowed()) { js("window.onNativeNotifPermission && window.onNativeNotifPermission(true)"); return@runOnUiThread }
                if (Build.VERSION.SDK_INT >= 33) {
                    setExternalUi(true)
                    try {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } catch (_: Exception) {
                        setExternalUi(false)
                        js("window.onNativeNotifPermission && window.onNativeNotifPermission(false)")
                    }
                } else {
                    // Notifications are switched off for the app in Android settings
                    openAppNotificationSettings()
                    js("window.onNativeNotifPermission && window.onNativeNotifPermission(false)")
                }
            }
        }
        @JavascriptInterface fun notify(title: String, body: String) { runOnUiThread { postNotification(title, body) } }

        // ---- Vibration ----
        @JavascriptInterface fun vibrate(pattern: String) { runOnUiThread { doVibrate(pattern, 100) } }
        @JavascriptInterface fun vibrateWithIntensity(pattern: String, intensityPct: Int) {
            runOnUiThread { doVibrate(pattern, intensityPct.coerceIn(10, 100)) }
        }

        // ---- Export a text file through the Android "save as" dialog ----
        @JavascriptInterface fun exportText(fileName: String, content: String) {
            runOnUiThread {
                pendingExport = content
                try { setExternalUi(true); exportLauncher.launch(fileName) }
                catch (e: Exception) {
                    setExternalUi(false)
                    pendingExport = null
                    js("window.onNativeExport && window.onNativeExport(false,false)")
                }
            }
        }

        // ---- Local JSON Auto-Backup ----
        @JavascriptInterface fun saveHistoryBackupJson(jsonContent: String): Boolean = writeLocalHistoryBackup(jsonContent)
        @JavascriptInterface fun loadHistoryBackupJson(): String = readLocalHistoryBackup()
        @JavascriptInterface fun getBackupStatusJson(): String = readBackupStatusJson()
        @JavascriptInterface fun exportBackupJson(fileName: String, content: String) {
            runOnUiThread {
                pendingJsonExport = content
                try { setExternalUi(true); exportJsonLauncher.launch(fileName) }
                catch (_: Exception) {
                    setExternalUi(false)
                    pendingJsonExport = null
                    js("window.onNativeJsonExport && window.onNativeJsonExport(false,false)")
                }
            }
        }

        // ---- Theme: window background + system bar icons follow the chosen palette ----
        @JavascriptInterface fun setThemeColors(topHex: String, midHex: String, bottomHex: String) {
            runOnUiThread {
                try {
                    themeTop = Color.parseColor(topHex)
                    themeMid = Color.parseColor(midHex)
                    themeBottom = Color.parseColor(bottomHex)
                } catch (_: Exception) { return@runOnUiThread }
                ui.edit().putInt("themeTop", themeTop).putInt("themeMid", themeMid).putInt("themeBottom", themeBottom).apply()
                applyThemeBackground()
            }
        }

        // ---- Support deep links (WhatsApp, Telegram & Email) ----
        @JavascriptInterface fun openSupportChannel(channel: String) {
            runOnUiThread {
                when (channel.trim().lowercase(Locale.ROOT)) {
                    "whatsapp" -> launchSupportLinks(
                        "whatsapp://send?phone=26775164287",
                        "https://wa.me/26775164287"
                    )
                    "telegram" -> launchSupportLinks(
                        "tg://resolve?domain=OnalennaAbednegoMotsiane",
                        "https://t.me/OnalennaAbednegoMotsiane"
                    )
                    "email" -> launchEmailSupport()
                }
            }
        }

        // ---- AI Auto-Respond Support via Firebase AI Logic (Gemini) ----
        @JavascriptInterface fun askAiSupport(requestId: String, historyJson: String, userMessage: String, appLang: String) {
            val cleanReqId = requestId.trim()
            if (cleanReqId.isEmpty()) return
            runOnUiThread {
                startAiSupportReply(cleanReqId, historyJson, userMessage, appLang)
            }
        }

        @JavascriptInterface fun cancelAiSupport() {
            runOnUiThread {
                activeAiRequestId = ""
                aiSupportJob?.cancel()
                aiSupportJob = null
            }
        }

        // ---- Betting sites ----
        @JavascriptInterface fun openBetwayWithPip() {
            runOnUiThread { launchBetwayWithPip() }
        }
        @JavascriptInterface fun openBet267WithPip() {
            runOnUiThread { launchBet267WithPip() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { keepSplashScreen }
        splashScreen.setOnExitAnimationListener { provider ->
            try {
                provider.view.animate()
                    .alpha(0f)
                    .setDuration(220L)
                    .withEndAction { try { provider.remove() } catch (_: Exception) { } }
                    .start()
            } catch (_: Exception) {
                try { provider.remove() } catch (_: Exception) { }
            }
        }
        super.onCreate(null) // the page restores itself from localStorage; never replay saved window state
        configureAppCheck(this, intent)
        // Never hold the system splash for more than ~1.8s, even if the page is slow
        handler.postDelayed({ keepSplashScreen = false }, 1800)

        windowLockTimeout = getSharedPreferences("protection", MODE_PRIVATE).getInt("lockTimeout", 1)
        fullscreenOn = ui.getBoolean("fullscreen", false)
        if (ui.getBoolean("alwaysOnDisplay", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pipAuto = if (ui.contains("pipAuto")) ui.getBoolean("pipAuto", true) else true
        pipAspect = normalizePipAspect(ui.getString("pipAspect", "9:16"))
        themeTop = ui.getInt("themeTop", themeTop)
        themeMid = ui.getInt("themeMid", themeMid)
        themeBottom = ui.getInt("themeBottom", themeBottom)

        initTts(ttsPrefs.getString("engine", "") ?: "")
        warmBrandCache()

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        if (Build.VERSION.SDK_INT in 29..34) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }

        root = FrameLayout(this)
        root.background = themeGradient()

        webView = createWebView()
        registerNetworkMonitor()
        root.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            // While floating in PiP the page keeps its full-screen layout: ignore bar/IME changes.
            if (pipFrozen || isInPip()) {
                v.setPadding(0, 0, 0, 0)
                return@setOnApplyWindowInsetsListener WindowInsetsCompat.CONSUMED
            }
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // True edge-to-edge: the WebView (and its background photo) always fills 100% of the screen behind
            // system bars; safe-area insets are forwarded to CSS so UI chrome clears bars without dark bands.
            v.setPadding(0, 0, 0, 0)
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            if (fullscreenOn || isInPip() || pipTransition) {
                safeTopCss = 0f; safeRightCss = 0f; safeBottomCss = 0f; safeLeftCss = 0f
            } else {
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                safeTopCss = kotlin.math.ceil(bars.top / density)
                safeRightCss = kotlin.math.ceil(bars.right / density)
                safeBottomCss = kotlin.math.ceil(bars.bottom / density)
                safeLeftCss = kotlin.math.ceil(bars.left / density)
                nonPipSafeTopCss = safeTopCss
                nonPipSafeRightCss = safeRightCss
                nonPipSafeBottomCss = safeBottomCss
                nonPipSafeLeftCss = safeLeftCss
            }
            pushSafeInsets()
            val kbCssPx = if (!isInPip() && !pipTransition && ime.bottom > 0) (ime.bottom / density).toInt() else 0
            if (kbCssPx != lastKeyboardCssPx) {
                lastKeyboardCssPx = kbCssPx
                js("window.onNativeKeyboard && window.onNativeKeyboard($kbCssPx)")
            }
            WindowInsetsCompat.CONSUMED
        }

        root.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val rw = right - left
            val rh = bottom - top
            if (pipFrozen) {
                if (pipExiting && !isInPip() && rw >= pipFrozenW * 0.85f && rh >= pipFrozenH * 0.85f) {
                    handler.removeCallbacks(unfreezeRunnable)
                    unfreezeFromPip()
                } else {
                    applyPipTransform()
                }
                return@addOnLayoutChangeListener
            }
            if (rw > 0 && rh > 0 && !isInPip()) {
                // Remember the last real full-size window (ignore the tiny PiP-sized layouts).
                if (lastFullW == 0 || rw >= lastFullW * 0.7f || rh >= lastFullH * 0.7f) {
                    lastFullW = rw; lastFullH = rh
                }
            }
            if (!isInPip() && !pipTransition && right > left && bottom > top) {
                val boundsKey = "$left/$top/$right/$bottom/$pipAuto/$pipAspect/$externalUi/$launchingAuth"
                if (boundsKey != lastPipSourceBoundsKey) {
                    lastPipSourceBoundsKey = boundsKey
                    updatePipParams()
                }
            }
        }

        applyThemeBackground()
        applySystemBars()
        updatePipParams()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) { webView.goBack(); return }
                val now = System.currentTimeMillis()
                if (!doubleExitEnabled()) { exitApplicationCleanly(); return }
                if (now - lastBack < 1800) exitApplicationCleanly()
                else {
                    lastBack = now
                    Toast.makeText(this@MainActivity, ns().backExitToast, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(resumed: Boolean = false): WebView = WebView(this).apply {
        setBackgroundColor(Color.BLACK)
        // Keep the page's render process at foreground priority even while a betting app is on top (PiP).
        // Without this Android may kill it for memory, which blanked the PiP window and replayed the splash.
        if (Build.VERSION.SDK_INT >= 26) {
            try { setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false) } catch (_: Exception) { }
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        // Alerts/tones may start without a tap (sound alerts, test sound, voice)
        settings.mediaPlaybackRequiresUserGesture = false
        if (Build.VERSION.SDK_INT >= 26) {
            settings.safeBrowsingEnabled = false
        }
        addJavascriptInterface(AppBridge(), "AndroidApp")
        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
                if (scheme == "file" || scheme == "about" || scheme == "data" || scheme == "javascript") {
                    return false
                }
                val host = uri.host?.lowercase(Locale.ROOT) ?: ""
                if (scheme == "whatsapp" || host == "wa.me" || host == "api.whatsapp.com") {
                    launchSupportLinks(
                        "whatsapp://send?phone=26775164287",
                        "https://wa.me/26775164287"
                    )
                    return true
                }
                if (scheme == "tg" || host == "t.me" || host == "telegram.me") {
                    launchSupportLinks(
                        "tg://resolve?domain=OnalennaAbednegoMotsiane",
                        "https://t.me/OnalennaAbednegoMotsiane"
                    )
                    return true
                }
                if (scheme == "mailto") {
                    launchEmailSupport()
                    return true
                }
                return try {
                    setExternalUi(true)
                    startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                        if (scheme == "http" || scheme == "https") {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                        }
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                    true
                } catch (_: Exception) {
                    setExternalUi(false)
                    false
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                keepSplashScreen = false
                pushSafeInsets(force = true)
                pushNetworkStatus(force = true)
                js("window.onPipChanged && window.onPipChanged(${isInPip()})")
                js("window.startLaunchSplash && window.startLaunchSplash()")
                handler.removeCallbacks(initialPermissionRunnable)
                handler.postDelayed(initialPermissionRunnable, 4500)
            }

            // The WebView's renderer process can be killed by Android (low memory) or crash.
            // Without this handler the whole app dies silently; instead rebuild the page.
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                this@MainActivity.handler.post { rebuildWebView() }
                return true
            }
        }
        loadUrl(if (resumed) "file:///android_asset/index.html?resumed=1" else "file:///android_asset/index.html")
    }

    private fun rebuildWebView() {
        if (isFinishing || isDestroyed || !::root.isInitialized) return
        try {
            val old = webView
            root.removeView(old)
            try { old.destroy() } catch (_: Exception) { }
        } catch (_: Exception) { }
        webView = createWebView(resumed = true) // after a renderer crash: very short splash
        root.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun exitApplicationCleanly() {
        if (!::webView.isInitialized) { finish(); return }
        try {
            webView.evaluateJavascript("window.clearAuthForExit && window.clearAuthForExit()") {
                if (!isFinishing) finish()
            }
            // If the page is busy and never answers, still exit
            handler.postDelayed({ if (!isFinishing) finish() }, 700)
        } catch (_: Exception) { finish() }
    }

    // ------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------
    private fun js(code: String) {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        try {
            webView.post {
                if (!isFinishing && !isDestroyed) {
                    try { webView.evaluateJavascript(code, null) } catch (_: Exception) { /* WebView may be tearing down */ }
                }
            }
        } catch (_: Exception) { /* Ignore lifecycle races during Activity shutdown */ }
    }

    // ---------------- Text-to-speech ----------------
    private fun initTts(engine: String) {
        ttsReady = false
        ttsCurrentVoice = ""
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) { }
        tts = null
        val listener = TextToSpeech.OnInitListener { status ->
            val engineUsed = engine
            if (status != TextToSpeech.SUCCESS) {
                if (engineUsed.isNotBlank()) {
                    // The chosen engine is gone (uninstalled?): fall back to the system default
                    ttsPrefs.edit().remove("engine").apply()
                    handler.post { initTts("") }
                } else {
                    js("window.onNativeTtsStatus && window.onNativeTtsStatus(false)")
                }
                return@OnInitListener
            }
            val t = tts ?: return@OnInitListener
            try {
                val res = t.setLanguage(Locale.US)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    t.language = Locale.getDefault()
                }
                t.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { guideEvent("start", utteranceId, 0, 0) }
                    override fun onDone(utteranceId: String?) { guideEvent("done", utteranceId, 0, 0) }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) { guideEvent("stop", utteranceId, 0, 0) }
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) { guideEvent("range", utteranceId, start, end) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (guideEvent("error", utteranceId, 0, 0)) return
                        js("window.onNativeTtsStatus && window.onNativeTtsStatus(false)")
                    }
                })
            } catch (_: Exception) { }
            ttsReady = true
            js("window.onNativeTtsStatus && window.onNativeTtsStatus(true)")
            // Say anything that was requested while the engine was starting (but never stale lines)
            val now = System.currentTimeMillis()
            val queued = ArrayList(ttsPending)
            ttsPending.clear()
            queued.filter { now - it.at < if (it.text.length > 1000) 120000 else 6000 }.forEach { speakNow(it) }
        }
        tts = try {
            if (engine.isBlank()) TextToSpeech(this, listener) else TextToSpeech(this, listener, engine)
        } catch (_: Exception) { null }
    }

    // Utterance ids for the guide look like gd|<token>|<chunkOffset>|<last 1/0>|<n>. Returns true when the id was a guide id.
    private fun guideEvent(ev: String, id: String?, a: Int, b: Int): Boolean {
        if (id == null || !id.startsWith("gd|")) return false
        val p = id.split("|")
        if (p.size < 5) return true
        val token = p[1]; val off = p[2].toIntOrNull() ?: 0; val last = p[3] == "1"
        when (ev) {
            "start" -> js("window.onGuideSpeech&&window.onGuideSpeech('start','$token',$off,0)")
            "range" -> js("window.onGuideSpeech&&window.onGuideSpeech('range','$token',${off + a},${off + b})")
            "done" -> if (last) js("window.onGuideSpeech&&window.onGuideSpeech('done','$token',0,0)")
            "stop" -> js("window.onGuideSpeech&&window.onGuideSpeech('stop','$token',0,0)")
            "error" -> js("window.onGuideSpeech&&window.onGuideSpeech('error','$token',0,0)")
        }
        return true
    }

    private fun speakNow(req: PendingSpeech) {
        val text = req.text.trim()
        if (text.isEmpty()) return
        val t = tts
        if (!ttsReady || t == null) {
            // Engine still starting (or died): keep the most recent lines and start it if needed
            if (req.flush) ttsPending.clear()
            if (ttsPending.size >= 4) ttsPending.removeAt(0)
            ttsPending.add(req)
            if (t == null) initTts(ttsPrefs.getString("engine", "") ?: "")
            return
        }
        try {
            if (req.voice.isNotBlank()) {
                if (ttsCurrentVoice != req.voice) {
                    val v = t.voices?.firstOrNull { it.name == req.voice }
                    if (v != null) { t.voice = v; ttsCurrentVoice = req.voice }
                    else if (ttsCurrentVoice.isNotEmpty()) { t.language = Locale.US; ttsCurrentVoice = "" } // chosen voice was removed
                }
            } else if (ttsCurrentVoice.isNotEmpty()) {
                t.language = Locale.US // setLanguage resets to the engine's default voice for that language
                ttsCurrentVoice = ""
            }
            t.setPitch(req.pitch.coerceIn(0.1f, 2.0f))
            t.setSpeechRate(req.rate.coerceIn(0.3f, 2.5f))
            val mode = if (req.flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val chunkLimit = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(850)
            val chunks = mutableListOf<String>()
            val offsets = mutableListOf<Int>()
            var remaining = text
            while (remaining.length > chunkLimit) {
                var cut = remaining.lastIndexOf(' ', chunkLimit)
                if (cut < chunkLimit / 2) cut = chunkLimit
                offsets.add(text.length - remaining.length)
                chunks.add(remaining.substring(0, cut))
                remaining = remaining.substring(cut).trimStart()
            }
            if (remaining.isNotEmpty()) { offsets.add(text.length - remaining.length); chunks.add(remaining) }
            chunks.forEachIndexed { index, chunk ->
                val chunkMode = if (index == 0) mode else TextToSpeech.QUEUE_ADD
                val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, req.volume) }
                val uid = if (req.guide.isNotEmpty()) "gd|" + req.guide + "|" + offsets[index] + "|" + (if (index == chunks.size - 1) "1" else "0") + "|" + index
                    else "pv_" + System.nanoTime()
                val result = t.speak(chunk, chunkMode, params, uid)
                if (result == TextToSpeech.ERROR) {
                    // Engine crashed: rebuild it and retry once
                    ttsPending.add(req)
                    initTts(ttsPrefs.getString("engine", "") ?: "")
                    return
                }
            }
        } catch (_: Exception) {
            js("window.onNativeTtsStatus && window.onNativeTtsStatus(false)")
        }
    }

    private fun buildVoicesJson(): String {
        val t = tts
        val arr = JSONArray()
        if (!ttsReady || t == null) return arr.toString()
        try {
            for (v in (t.voices ?: emptySet())) {
                val feats = v.features ?: emptySet<String>()
                if (feats.contains("notInstalled")) continue
                arr.put(
                    JSONObject()
                        .put("name", v.name)
                        .put("locale", v.locale.toLanguageTag())
                        .put("quality", v.quality)
                        .put("network", v.isNetworkConnectionRequired)
                )
            }
        } catch (_: Exception) { }
        return arr.toString()
    }

    private fun buildEnginesJson(): String {
        val t = tts
        val arr = JSONArray()
        if (t == null) return arr.toString()
        try {
            val current = ttsPrefs.getString("engine", "").orEmpty().ifBlank { t.defaultEngine ?: "" }
            for (e in t.engines) {
                arr.put(JSONObject().put("name", e.name).put("label", e.label ?: e.name).put("current", e.name == current))
            }
        } catch (_: Exception) { }
        return arr.toString()
    }

    private fun runConnectivityProbe() {
        if (probeRunning) return
        probeRunning = true
        probeExec.execute {
            var ok = false
            val urls = arrayOf("https://connectivitycheck.gstatic.com/generate_204", "https://www.google.com/generate_204", "https://cp.cloudflare.com/generate_204")
            for (u in urls) {
                var c: HttpURLConnection? = null
                try {
                    c = (URL(u).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2500; readTimeout = 2500; instanceFollowRedirects = false; useCaches = false; requestMethod = "GET"
                    }
                    if (c.responseCode == 204) { ok = true }
                } catch (_: Exception) { } finally { try { c?.disconnect() } catch (_: Exception) { } }
                if (ok) break
            }
            val changed = !probeKnown || probeOk != ok
            probeOk = ok; probeKnown = true; probeRunning = false
            if (changed) handler.post { pushNetworkStatus(force = true) }
        }
    }

    private fun hasAttachedInternetNetwork(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) { false }
    }

    private fun isNetworkOnline(): Boolean {
        if (!hasAttachedInternetNetwork()) return false
        if (probeKnown) return probeOk
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        } catch (_: Exception) { false }
    }

    /** "wifi", "cellular", "ethernet" or "none". A VPN is looked through to the real carrier underneath. */
    private fun getNetworkType(): String {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "none"
            fun kind(c: NetworkCapabilities?): String = when {
                c == null -> "none"
                c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "none"
            }
            val active = cm.activeNetwork ?: return "none"
            val k = kind(cm.getNetworkCapabilities(active))
            if (k != "none") return k
            @Suppress("DEPRECATION")
            for (n in cm.allNetworks) {
                val c = cm.getNetworkCapabilities(n) ?: continue
                if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
                val kk = kind(c); if (kk != "none") return kk
            }
            "none"
        } catch (_: Exception) { "none" }
    }

    /** Name of the mobile carrier ("Mascom", "Orange" ...) or "Wi-Fi" / "Ethernet". */
    private fun getNetworkProvider(type: String): String {
        return try {
            when (type) {
                "wifi" -> "Wi-Fi"
                "ethernet" -> "Ethernet"
                "cellular" -> {
                    var tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                    if (Build.VERSION.SDK_INT >= 24) {
                        val subId = android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
                        if (subId != android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID) tm = tm?.createForSubscriptionId(subId) ?: tm
                    }
                    (tm?.networkOperatorName ?: "").trim().replace(Regex("[^\\p{L}\\p{N} .&-]"), "").take(18).ifEmpty { "Mobile data" }
                }
                else -> ""
            }
        } catch (_: Exception) { if (type == "cellular") "Mobile data" else "" }
    }

    private fun getNetworkStrengthBars(): Int {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return 0
            val net = cm.activeNetwork ?: return 0
            val caps = cm.getNetworkCapabilities(net) ?: return 0
            val online = isNetworkOnline()
            if (!online) return 0

            if (Build.VERSION.SDK_INT >= 29) {
                val rssi = caps.signalStrength
                if (rssi != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && rssi > Int.MIN_VALUE) {
                    return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        when {
                            rssi >= -85 -> 4
                            rssi >= -95 -> 3
                            rssi >= -105 -> 2
                            else -> 1
                        }
                    } else {
                        when {
                            rssi >= -55 -> 4
                            rssi >= -67 -> 3
                            rssi >= -78 -> 2
                            else -> 1
                        }
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= 28 && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                try {
                    val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                    val level = tm?.signalStrength?.level ?: -1
                    if (level >= 0) return level.coerceIn(1, 4)
                } catch (_: Exception) { }
            }

            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                return 4
            }

            val downKbps = caps.linkDownstreamBandwidthKbps
            when {
                downKbps >= 10_000 -> 4
                downKbps >= 3_000 -> 3
                downKbps >= 500 -> 2
                else -> 1
            }
        } catch (_: Exception) {
            if (isNetworkOnline()) 2 else 0
        }
    }

    /** Pushes online/bars to the page. Signal-strength callbacks fire many times a second, so identical
     *  values are dropped and changes are limited to one per second. */
    private fun pushNetworkStatus(force: Boolean = false) {
        val online = isNetworkOnline()
        val bars = if (online) getNetworkStrengthBars() else 0
        val type = getNetworkType()
        val provider = getNetworkProvider(type)
        val key = "$online/$bars/$type/$provider"
        val t = System.currentTimeMillis()
        if (!force && key == lastNetKey) return
        lastNetKey = key
        lastNetPush = t
        js("window.onNativeNetworkStatus && window.onNativeNetworkStatus($online, $bars, ${JSONObject.quote(type)}, ${JSONObject.quote(provider)})")
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    pushNetworkStatus(); runConnectivityProbe()
                }
                override fun onLost(network: Network) {
                    probeKnown = false; probeOk = false
                    pushNetworkStatus(force = true); runConnectivityProbe()
                }
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    pushNetworkStatus(); runConnectivityProbe()
                }
                override fun onUnavailable() {
                    js("window.onNativeNetworkStatus && window.onNativeNetworkStatus(false, 0, 'none', '')")
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
            handler.removeCallbacks(probeLoop); handler.post(probeLoop)
        } catch (_: Exception) { }
    }

    private fun getBackupFile(): File {
        val dir = File(filesDir, "backups")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "signal_history_backup.json")
    }

    @Synchronized
    private fun writeLocalHistoryBackup(jsonContent: String): Boolean {
        return try {
            val target = getBackupFile()
            val tmp = File(target.parentFile, "signal_history_backup.json.tmp")
            tmp.writeText(jsonContent, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(jsonContent, Charsets.UTF_8)
                tmp.delete()
            }
            val nowMs = System.currentTimeMillis()
            getSharedPreferences("backup", MODE_PRIVATE).edit()
                .putLong("lastBackupAt", nowMs)
                .putLong("sizeBytes", target.length())
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    private fun readLocalHistoryBackup(): String {
        return try {
            val file = getBackupFile()
            if (file.exists() && file.length() > 0L) file.readText(Charsets.UTF_8) else ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun readBackupStatusJson(): String {
        return try {
            val file = getBackupFile()
            val exists = file.exists() && file.length() > 0L
            val prefs = getSharedPreferences("backup", MODE_PRIVATE)
            val lastAt = if (exists) prefs.getLong("lastBackupAt", file.lastModified()) else 0L
            val size = if (exists) file.length() else 0L
            """{"exists":$exists,"lastBackupAt":$lastAt,"sizeBytes":$size,"fileName":"signal_history_backup.json"}"""
        } catch (_: Exception) {
            """{"exists":false,"lastBackupAt":0,"sizeBytes":0,"fileName":"signal_history_backup.json"}"""
        }
    }

    private fun ensureGuidePdfFile(): File {
        val out = File(cacheDir, "Aviator_Predictor_Field_Guide.pdf")
        val prefs = getSharedPreferences("guide_pdf", MODE_PRIVATE)
        val savedVer = prefs.getInt("version", 0)
        if (!out.exists() || out.length() == 0L || savedVer != GuidePdfBuilder.VERSION) {
            try {
                val tmp = File(cacheDir, "Aviator_Predictor_Field_Guide.pdf.tmp")
                GuidePdfBuilder.buildPdf(tmp)
                if (tmp.exists() && tmp.length() > 0L) {
                    if (out.exists()) out.delete()
                    if (!tmp.renameTo(out)) {
                        tmp.copyTo(out, overwrite = true)
                        tmp.delete()
                    }
                    prefs.edit().putInt("version", GuidePdfBuilder.VERSION).apply()
                    return out
                }
            } catch (_: Throwable) { }
            if (!out.exists() || out.length() == 0L) {
                assets.open("Aviator_Predictor_Field_Guide.pdf").use { inp ->
                    FileOutputStream(out).use { fos -> inp.copyTo(fos) }
                }
            }
        }
        return out
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun showFieldGuidePdfDialog() {
        pdfDialog?.dismiss()
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        pdfDialog = dialog

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0b161e"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#06151c"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val strings = ns()
        val titleView = TextView(this).apply {
            text = strings.pdfTitle
            setTextColor(Color.parseColor("#00ff88"))
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val readAloudBtn = Button(this).apply {
            text = strings.pdfReadAloud
            setTextColor(Color.parseColor("#06151c"))
            setBackgroundColor(Color.parseColor("#00ff88"))
            textSize = 10f
            minHeight = dp(48)
            setPadding(dp(9), 0, dp(9), 0)
            setOnClickListener {
                dialog.dismiss()
                webView.post {
                    webView.evaluateJavascript("window.navTo && window.navTo('guide')", null)
                    handler.postDelayed({
                        js("var b=document.querySelector('#screen-guide .fg-page:not(.cover) .fg-read-btn'); if(b) b.click();")
                    }, 450)
                }
            }
        }
        val saveBtn = Button(this).apply {
            text = strings.pdfSavePdf
            setTextColor(Color.parseColor("#06151c"))
            setBackgroundColor(Color.parseColor("#00b868"))
            textSize = 11f
            minHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                try { setExternalUi(true); exportPdfLauncher.launch("Aviator_Predictor_Field_Guide.pdf") }
                catch (_: Exception) { setExternalUi(false); Toast.makeText(this@MainActivity, strings.saveLaunchErr, Toast.LENGTH_SHORT).show() }
            }
        }
        val closeBtn = Button(this).apply {
            text = strings.pdfClose
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1e3a44"))
            textSize = 11f
            minHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(8)
            layoutParams = lp
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(titleView)
        topBar.addView(readAloudBtn)
        topBar.addView(saveBtn)
        topBar.addView(closeBtn)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#0b161e"))
        }
        val pagesColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(12), dp(10), dp(24))
        }
        val loadingLabel = TextView(this).apply {
            text = strings.pdfRendering
            setTextColor(Color.parseColor("#a9c8be"))
            gravity = Gravity.CENTER
            setPadding(0, dp(32), 0, dp(32))
        }
        pagesColumn.addView(loadingLabel)
        scroll.addView(pagesColumn)

        container.addView(topBar)
        container.addView(scroll)
        dialog.setContentView(container)
        dialog.show()

        val bitmaps = mutableListOf<Bitmap>()
        dialog.setOnDismissListener {
            if (pdfDialog === dialog) pdfDialog = null
            // free the page bitmaps as soon as the viewer closes
            try { pagesColumn.removeAllViews() } catch (_: Exception) { }
            bitmaps.forEach { try { if (!it.isRecycled) it.recycle() } catch (_: Exception) { } }
            bitmaps.clear()
        }
        Thread {
            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            var total = 0
            try {
                val file = ensureGuidePdfFile()
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(pfd)
                total = renderer.pageCount
                // Moderate width keeps every page bitmap small enough for low-memory phones
                val targetW = (resources.displayMetrics.widthPixels - dp(20)).coerceIn(540, 900)
                for (i in 0 until total) {
                    if (!dialog.isShowing) break
                    var page: PdfRenderer.Page? = null
                    var bmp: Bitmap? = null
                    try {
                        page = renderer.openPage(i)
                        val targetH = ((targetW.toFloat() / page.width.toFloat()) * page.height.toFloat()).toInt().coerceAtLeast(1)
                        bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    } catch (_: OutOfMemoryError) {
                        bmp?.recycle(); bmp = null
                    } finally {
                        try { page?.close() } catch (_: Exception) { }
                    }
                    if (bmp == null) break // out of memory: stop and show what was rendered
                    val pageIndex = i
                    val ready = bmp
                    runOnUiThread {
                        if (!dialog.isShowing) { ready.recycle(); return@runOnUiThread }
                        if (bitmaps.isEmpty()) pagesColumn.removeAllViews()
                        bitmaps.add(ready)
                        val img = ImageView(this).apply {
                            setImageBitmap(ready)
                            adjustViewBounds = true
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                        }
                        val caption = TextView(this).apply {
                            text = strings.formatPageOf(pageIndex + 1, total)
                            setTextColor(Color.parseColor("#7fb3a3"))
                            textSize = 11f
                            gravity = Gravity.CENTER
                            setPadding(0, dp(4), 0, dp(14))
                        }
                        pagesColumn.addView(img)
                        pagesColumn.addView(caption)
                        titleView.text = strings.formatPdfPages(total)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { renderer?.close() } catch (_: Throwable) { }
                try { pfd?.close() } catch (_: Throwable) { }
            }
            runOnUiThread {
                if (dialog.isShowing && bitmaps.isEmpty()) {
                    pagesColumn.removeAllViews()
                    pagesColumn.addView(TextView(this).apply {
                        text = strings.pdfRenderErr
                        setTextColor(Color.parseColor("#ffb74d"))
                        gravity = Gravity.CENTER
                        setPadding(0, dp(24), 0, dp(24))
                    })
                }
            }
        }.start()
    }

    private fun isInPip(): Boolean = Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode

    // The photograph is drawn by the page itself and must never be tinted: every native layer behind it is plain black.
    private fun themeGradient() = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.BLACK, Color.BLACK, Color.BLACK)
    )

    private fun applyThemeBackground() {
        if (!::root.isInitialized || isInPip()) return
        root.background = themeGradient()
        window.decorView.setBackgroundColor(Color.BLACK)
        applySystemBars()
    }

    private fun syncSafeInsetsFromRoot() {
        if (!::root.isInitialized) return
        if (fullscreenOn || isInPip()) {
            safeTopCss = 0f; safeRightCss = 0f; safeBottomCss = 0f; safeLeftCss = 0f
            return
        }
        val rootInsets = ViewCompat.getRootWindowInsets(root)
        if (rootInsets != null) {
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            val bars = rootInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            safeTopCss = kotlin.math.ceil(bars.top / density)
            safeRightCss = kotlin.math.ceil(bars.right / density)
            safeBottomCss = kotlin.math.ceil(bars.bottom / density)
            safeLeftCss = kotlin.math.ceil(bars.left / density)
            nonPipSafeTopCss = safeTopCss
            nonPipSafeRightCss = safeRightCss
            nonPipSafeBottomCss = safeBottomCss
            nonPipSafeLeftCss = safeLeftCss
        } else {
            safeTopCss = nonPipSafeTopCss
            safeRightCss = nonPipSafeRightCss
            safeBottomCss = nonPipSafeBottomCss
            safeLeftCss = nonPipSafeLeftCss
        }
    }

    private fun pushSafeInsets(force: Boolean = false) {
        val key = "$safeTopCss/$safeRightCss/$safeBottomCss/$safeLeftCss"
        if (!force && key == lastPushedSafeInsetsKey) return
        lastPushedSafeInsetsKey = key
        js("window.onNativeSafeInsets && window.onNativeSafeInsets($safeTopCss,$safeRightCss,$safeBottomCss,$safeLeftCss)")
    }

    /** Shows/hides the status + navigation bars (true immersive mode) and sets icon contrast. */
    private fun applySystemBars() {
        if (!::root.isInitialized || isInPip()) return
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        val darkBg = true // dark surround: always light status/navigation icons
        controller.isAppearanceLightStatusBars = !darkBg
        controller.isAppearanceLightNavigationBars = !darkBg
        if (fullscreenOn) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(root)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android brings the bars back after dialogs/keyboard/swipes: hide them again
        if (hasFocus) {
            applySystemBars()
            // Keep Android's auto-enter parameters armed every time the app is in front again.
            if (!isInPip()) updatePipParams()
        }
    }

    private fun setExternalUi(active: Boolean) {
        if (externalUi == active) return
        externalUi = active
        if (active) externalUiAt = System.currentTimeMillis()
        updatePipParams()
    }

    private fun launchSupportLinks(vararg urls: String) {
        setExternalUi(true)
        var lastWebIntent: Intent? = null
        for (raw in urls) {
            try {
                val uri = Uri.parse(raw)
                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    if (scheme == "http" || scheme == "https") {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (scheme == "http" || scheme == "https") {
                    lastWebIntent = intent
                }
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // fall back to next URI
            } catch (_: Exception) {
                // fall back to next URI
            }
        }
        if (lastWebIntent != null) {
            try {
                val chooser = Intent.createChooser(lastWebIntent, "Open link").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(chooser)
                return
            } catch (_: Exception) { }
        }
        setExternalUi(false)
        Toast.makeText(this, "No app found to open support link.", Toast.LENGTH_SHORT).show()
    }

    private fun launchEmailSupport() {
        setExternalUi(true)
        val subject = Uri.encode("ABK Aviator Predictor Support")
        val mailtoWithSubject = Uri.parse("mailto:onas3mots33@gmail.com?subject=$subject")
        val mailtoPlain = Uri.parse("mailto:onas3mots33@gmail.com")
        val candidates = listOf(
            Intent(Intent.ACTION_SENDTO, mailtoWithSubject),
            Intent(Intent.ACTION_VIEW, mailtoPlain)
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // fallback to next intent
            } catch (_: Exception) {
                // fallback to next intent
            }
        }
        setExternalUi(false)
        Toast.makeText(this, "No email app found.", Toast.LENGTH_SHORT).show()
    }

    // ---- Betting sites ----
    private val betwayAviatorUrl = "https://www.betway.co.bw/lobby/Casino/featured/Aviator"
    private val bet267Url = "https://bet267.co.bw/spribe/8203"

    private val pendingPipSiteTimeoutRunnable = Runnable {
        pendingPipOnSiteLaunch = false
        updatePipParams()
    }

    /**
     * Enters PiP (when allowed) and only then opens the betting site, so the predictor is already a
     * floating window on top when the browser appears. Falls back to opening the site directly.
     */
    private fun enterPipNowSilently(): Boolean = beginPip(fromUserGesture = false)

    /**
     * Launches the betting app/site FIRST synchronously inside the active user gesture so
     * Android 10-16 Background Activity Launch (BAL) restrictions never block or drop the Intent.
     * As MainActivity leaves the foreground for Betway/Bet267, onUserLeaveHint() smoothly enters PiP.
     */
    private fun launchUrlWithPip(url: String) {
        if (isFinishing || isDestroyed) return
        handler.removeCallbacks(pendingPipSiteTimeoutRunnable)

        if (isInPip()) {
            pendingPipOnSiteLaunch = false
            openUrlInBrowser(url, markExternal = false)
            return
        }

        val canPip = pipSupported() && pipAllowedByUser()
        if (!canPip && pipSupported() && !pipAllowedByUser()) {
            Toast.makeText(this, ns().pipEnableSettings, Toast.LENGTH_SHORT).show()
        }

        pdfDialog?.dismiss()
        hideSoftKeyboard()
        if (lastKeyboardCssPx != 0) {
            lastKeyboardCssPx = 0
            js("window.onNativeKeyboard && window.onNativeKeyboard(0)")
        }

        // Keep externalUi false so onUserLeaveHint() is allowed to float Predictor over the betting app.
        setExternalUi(false)
        pendingPipOnSiteLaunch = canPip
        if (canPip) {
            updatePipParams()
            try {
                tryEnterPipWithFallback()
            } catch (e: Exception) {
                android.util.Log.w("PredictorPiP", "launchUrlWithPip enterPip failed: ${e.message}")
            }
        }

        val launched = openUrlInBrowser(url, markExternal = false)
        if (!launched) {
            pendingPipOnSiteLaunch = false
            updatePipParams()
            return
        }

        if (canPip) {
            handler.postDelayed(pendingPipSiteTimeoutRunnable, 3000)
        }
    }

    private fun launchBetwayWithPip() = launchUrlWithPip(betwayAviatorUrl)

    private fun launchBet267WithPip() = launchUrlWithPip(bet267Url)

    // Package lookup for the betting apps is done once on a background thread. Scanning every launcher app
    // and loading each label on the UI thread froze the window for seconds (black / flickering PiP).
    private val brandPackageCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val brandScanned = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun warmBrandCache() {
        Thread {
            for (b in listOf("bet267", "betway")) {
                try {
                    val pkg = scanInstalledApp(b)
                    if (pkg != null) brandPackageCache[b] = pkg else brandPackageCache.remove(b)
                } catch (_: Exception) { }
                brandScanned[b] = true
            }
        }.start()
    }

    /** Cached result; never blocks the UI thread once the background scan has finished. */
    private fun findInstalledApp(brand: String): String? {
        if (brandScanned[brand] == true) return brandPackageCache[brand]
        return null // scan still running: caller falls back to the link / browser instead of freezing
    }

    /** Finds an installed app whose launcher label contains [brand] (e.g. "bet267", "betway"). Slow: background only. */
    private fun scanInstalledApp(brand: String): String? {
        return try {
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            packageManager.queryIntentActivities(main, 0)
                .firstOrNull {
                    it.activityInfo.packageName != packageName &&
                        !it.activityInfo.packageName.startsWith("org.chromium.webapk") &&
                        !it.activityInfo.packageName.startsWith("com.google.android.apps.chrome") &&
                        (it.loadLabel(packageManager).toString().replace(" ", "").contains(brand, ignoreCase = true) ||
                         it.activityInfo.packageName.contains(brand, ignoreCase = true))
                }?.activityInfo?.packageName
        } catch (_: Exception) { null }
    }

    /** Friendly name shown to the user while a betting site is opening. */
    private fun siteLabel(url: String): String = when {
        url.contains("bet267", true) -> "Bet267"
        url.contains("betway", true) -> "Betway"
        else -> "betting site"
    }

    /** Best intent for a betting URL: installed app deep link, else installed app launcher, else browser. */
    private fun siteIntent(url: String): Pair<Intent, String> {
        val brand = when {
            url.contains("bet267", true) -> "bet267"
            url.contains("betway", true) -> "betway"
            else -> null
        }
        if (brand != null) {
            val pkg = findInstalledApp(brand)
            if (pkg != null) {
                val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    setPackage(pkg)
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val handles = try {
                    packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()
                } catch (_: Exception) { false }
                if (handles) return Pair(view, "app:$pkg")
                val launch = packageManager.getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return Pair(launch, "app-home:$pkg")
                }
            }
        }
        val web = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Pair(web, "browser")
    }

    /** Tells the user which site is opening ("Opening Betway…" / "Opening Bet267…") before the launch. */
    private fun announceOpening(url: String) {
        val label = siteLabel(url)
        try { Toast.makeText(this, "Opening $label…", Toast.LENGTH_SHORT).show() } catch (_: Exception) { }
        js("window.onNativeOpeningSite && window.onNativeOpeningSite(" + org.json.JSONObject.quote(label) + ")")
    }

    /** Opens the betting app when it explicitly handles the URL, otherwise a browser. */
    private fun openUrlInBrowser(url: String, markExternal: Boolean = true): Boolean {
        try {
            if (markExternal) setExternalUi(true)
            val uri = Uri.parse(url)
            // Prefer an installed betting app only when it resolves the actual URL.
            // Do not use FLAG_ACTIVITY_REQUIRE_NON_BROWSER here: most betting links are
            // normal HTTPS URLs and that flag makes Android reject them on devices where
            // the site is meant to open in Chrome/another browser.
            val (intent, _) = siteIntent(url)
            // Do not pre-check with resolveActivity(MATCH_DEFAULT_ONLY): app launcher intents carry no
            // DEFAULT category, so the check always failed and silently skipped the installed app.
            // Just try it and fall back to the web link when the launch is rejected.
            try {
                announceOpening(url)
                startActivity(intent)
                return true
            } catch (_: Exception) {
                // Continue to the direct web intent fallback below.
            }

            val web = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(web)
                return true
            } catch (_: Exception) {
                val chooser = Intent.createChooser(web, "Open " + siteLabel(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(chooser)
                return true
            }
        } catch (_: Exception) {
            if (markExternal) setExternalUi(false)
            Toast.makeText(this, "Could not open " + siteLabel(url) + ".", Toast.LENGTH_SHORT).show()
            return false
        }
    }

    private fun startAiSupportReply(
        requestId: String,
        historyJson: String,
        userMessage: String,
        appLang: String
    ) {
        aiSupportJob?.cancel()
        activeAiRequestId = requestId
        aiSupportJob = lifecycleScope.launch {
            val reqQuoted = JSONObject.quote(requestId)
            try {
                supportAiResponder.streamReply(
                    historyJson = historyJson,
                    userMessage = userMessage,
                    appLang = appLang,
                    onResetAttempt = {
                        if (activeAiRequestId == requestId) {
                            js("window.onAiSupportReset && window.onAiSupportReset($reqQuoted)")
                        }
                    },
                    onChunk = { delta ->
                        if (activeAiRequestId == requestId) {
                            val deltaQuoted = JSONObject.quote(delta)
                            js("window.onAiSupportChunk && window.onAiSupportChunk($reqQuoted,$deltaQuoted)")
                        }
                    },
                    onComplete = { fullText ->
                        if (activeAiRequestId == requestId) {
                            val fullQuoted = JSONObject.quote(fullText)
                            js("window.onAiSupportDone && window.onAiSupportDone($reqQuoted,$fullQuoted)")
                        }
                    },
                    onError = { errMsg ->
                        if (activeAiRequestId == requestId) {
                            val errQuoted = JSONObject.quote(errMsg)
                            js("window.onAiSupportError && window.onAiSupportError($reqQuoted,$errQuoted)")
                        }
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeAiRequestId == requestId) {
                    val errQuoted = JSONObject.quote(e.localizedMessage ?: "AI support error.")
                    js("window.onAiSupportError && window.onAiSupportError($reqQuoted,$errQuoted)")
                }
            }
        }
    }

    // ---- Picture-in-Picture ----
    private fun normalizePipAspect(mode: String?): String = when (mode?.trim()) {
        "3:4", "1:1", "16:9" -> mode.trim()
        else -> "9:16"
    }

    private fun resolvePipRational(mode: String): Rational = when (normalizePipAspect(mode)) {
        "3:4" -> Rational(3, 4)
        "1:1" -> Rational(1, 1)
        "16:9" -> Rational(16, 9)
        else -> Rational(9, 16)
    }

    private fun pipSupported(): Boolean =
        Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipStatusJson(): String {
        val obj = JSONObject()
            .put("supported", pipSupported())
            .put("allowed", pipAllowedByUser())
            .put("inPip", isInPip())
            .put("autoEnter", pipAuto)
            .put("aspect", pipAspect)
            .put("sdk", Build.VERSION.SDK_INT)
        return obj.toString()
    }

    private fun openAppPipSettings() {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, ns().pipUnsupported, Toast.LENGTH_LONG).show()
            return
        }
        setExternalUi(true)
        try {
            startActivity(
                Intent(
                    "android.settings.PICTURE_IN_PICTURE_SETTINGS",
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                setExternalUi(false)
            }
        }
    }

    private fun setPipAutoEnterInternal(enabled: Boolean, silent: Boolean) {
        runOnUiThread {
            val changed = pipAuto != enabled
            pipAuto = enabled
            ui.edit().putBoolean("pipAuto", enabled).apply()
            lastPipSourceBoundsKey = ""
            updatePipParams()
            if (!silent && enabled && changed && pipSupported() && !pipAllowedByUser()) {
                Toast.makeText(this@MainActivity, ns().pipEnableSettings, Toast.LENGTH_LONG).show()
                openAppPipSettings()
            }
            js("window.refreshPipStatusUI && window.refreshPipStatusUI()")
        }
    }

    /** Returns the visible Home content height (header down through Get Prediction) inside full-screen px. */
    private fun resolvePipContentHeight(fw: Int, fh: Int): Int {
        if (fh <= 0 || fw <= 0) return fh
        if (pipContentHpx > 0) return pipContentHpx.coerceIn((fh * 0.45f).toInt(), fh)
        // Clean 9:16 top slice fallback before JS reports the exact measured height.
        return (fw / 0.5625f).toInt().coerceIn((fh * 0.55f).toInt(), fh)
    }

    @RequiresApi(26)
    private fun pipSourceRect(r: Rational): android.graphics.Rect? {
        if (!::root.isInitialized) return null
        val fw = if (pipFrozen) pipFrozenW else if (lastFullW > 0) lastFullW else root.width
        val fh = if (pipFrozen) pipFrozenH else if (lastFullH > 0) lastFullH else root.height
        if (fw <= 0 || fh <= 0) return null
        val contentH = if (pipFrozen && pipFrozenContentH > 0) pipFrozenContentH else resolvePipContentHeight(fw, fh)
        val a = r.toFloat().coerceIn(0.42f, 2.38f)
        var rw = fw.toFloat()
        var rh = fw / a
        if (rh > contentH) {
            rh = contentH.toFloat()
            rw = contentH * a
        }
        val loc = IntArray(2)
        root.getLocationInWindow(loc)
        val left = loc[0] + ((fw - rw) * 0.5f).toInt()
        val top = loc[1]
        val w = rw.toInt().coerceAtLeast(2)
        val h = rh.toInt().coerceAtLeast(2)
        return android.graphics.Rect(left, top, left + w, top + h)
    }

    @RequiresApi(26)
    private fun buildPipParams(
        aspectRatio: Rational = resolvePipRational(pipAspect),
        withRect: Boolean = true
    ): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        builder.setAspectRatio(aspectRatio)
        if (withRect) {
            try { pipSourceRect(aspectRatio)?.let { builder.setSourceRectHint(it) } } catch (_: Exception) { }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setAutoEnterEnabled((pipAuto || pendingPipOnSiteLaunch) && !pipBlocked() && !isInPip())
            // Keep false for WebView so One UI scales the window smoothly without black half-screen tile tearing.
            builder.setSeamlessResizeEnabled(false)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            builder.setTitle("Predictor")
            builder.setSubtitle("Live Signal")
        }
        return builder.build()
    }

    @RequiresApi(26)
    private fun tryEnterPipWithFallback(): Boolean {
        val order = listOf(pipAspect, "9:16", "3:4", "1:1", "16:9").distinct()
        for (mode in order) {
            try {
                if (enterPictureInPictureMode(buildPipParams(resolvePipRational(mode), withRect = false))) return true
            } catch (e: Exception) {
                android.util.Log.w("PredictorPiP", "buildPipParams($mode) failed: ${e.message}")
            }
        }
        // Minimal builder fallback without API 31/33 optional flags for strict ROMs/emulators.
        for (mode in listOf("9:16", "16:9")) {
            try {
                val minimal = PictureInPictureParams.Builder()
                    .setAspectRatio(resolvePipRational(mode))
                    .build()
                if (enterPictureInPictureMode(minimal)) return true
            } catch (e: Exception) {
                android.util.Log.w("PredictorPiP", "minimal PiP($mode) failed: ${e.message}")
            }
        }
        // Final fallback using platform default aspect ratio.
        return try {
            @Suppress("DEPRECATION")
            enterPictureInPictureMode()
            true
        } catch (e: Exception) {
            android.util.Log.w("PredictorPiP", "default enterPictureInPictureMode() failed: ${e.message}")
            false
        }
    }

    /** True while a system dialog / picker / auth is in front, where entering PiP would be wrong. */
    private fun pipBlocked(): Boolean {
        if (launchingAuth) return true
        // Safety net: an "external UI" flag can never block PiP for more than 90 seconds.
        return externalUi && System.currentTimeMillis() - externalUiAt < 90_000L
    }

    // ---- Reconstructed PiP core: freeze WebView at phone width, FIT-scale & center content box ----
    private fun freezeForPip(): Boolean {
        if (pipFrozen) return true
        if (!::root.isInitialized || !::webView.isInitialized) return false
        val w = if (lastFullW > 0) lastFullW else webView.width
        val h = if (lastFullH > 0) lastFullH else webView.height
        if (w <= 0 || h <= 0) return false
        pipFrozenW = w
        pipFrozenH = h
        pipFrozenContentH = resolvePipContentHeight(w, h)
        pipExiting = false
        handler.removeCallbacks(unfreezeRunnable)
        val lp = webView.layoutParams as? FrameLayout.LayoutParams
        if (lp == null || lp.width != w || lp.height != h || lp.gravity != (android.view.Gravity.TOP or android.view.Gravity.START)) {
            webView.layoutParams = FrameLayout.LayoutParams(
                w, h, android.view.Gravity.TOP or android.view.Gravity.START
            )
        }
        webView.pivotX = 0f
        webView.pivotY = 0f
        pipFrozen = true
        applyPipTransform()
        return true
    }

    private fun applyPipTransform() {
        if (!pipFrozen || !::root.isInitialized || !::webView.isInitialized) return
        val rw = root.width
        val rh = root.height
        if (rw <= 0 || rh <= 0 || pipFrozenW <= 0 || pipFrozenH <= 0) return
        // FIT scale (min) for the ENTIRE app UI (pipFrozenW x pipFrozenH), centered inside the PiP window with zero clipping.
        val s = kotlin.math.min(rw / pipFrozenW.toFloat(), rh / pipFrozenH.toFloat())
        val scaledW = pipFrozenW * s
        val scaledH = pipFrozenH * s
        webView.clipBounds = null
        webView.scaleX = s
        webView.scaleY = s
        webView.translationX = (rw - scaledW) * 0.5f
        webView.translationY = (rh - scaledH) * 0.5f
    }

    private fun unfreezeFromPip() {
        if (!pipFrozen) return
        pipFrozen = false
        pipExiting = false
        pipFrozenContentH = 0
        handler.removeCallbacks(unfreezeRunnable)
        if (!::webView.isInitialized) return
        webView.clipBounds = null
        webView.translationX = 0f
        webView.translationY = 0f
        webView.scaleX = 1f
        webView.scaleY = 1f
        webView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        if (::root.isInitialized) {
            ViewCompat.requestApplyInsets(root)
        }
    }

    /**
     * Single entry point for every way into PiP (Home / Recents, betting-site tap, direct call).
     * Never mutates WebView layout/clipBounds until onPictureInPictureModeChanged(true) confirms
     * entry, so rejected attempts never freeze or clip the full-screen UI.
     */
    private fun beginPip(fromUserGesture: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 26 || isFinishing || isDestroyed) return false
        if (isInPip()) return true
        if (pipTransition && pipRequested) return true
        if (!pipSupported() || !pipAllowedByUser()) return false
        return try {
            pdfDialog?.dismiss()
            hideSoftKeyboard()
            if (lastKeyboardCssPx != 0) {
                lastKeyboardCssPx = 0
                js("window.onNativeKeyboard && window.onNativeKeyboard(0)")
            }
            pipRequested = true
            pipTransition = true
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
            handler.postDelayed(pipTransitionTimeoutRunnable, 1200)
            val entered = tryEnterPipWithFallback()
            if (!entered) {
                handler.removeCallbacks(pipTransitionTimeoutRunnable)
                pipRequested = false
                pipTransition = false
            }
            entered
        } catch (e: Exception) {
            android.util.Log.w("PredictorPiP", "beginPip exception: ${e.message}")
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
            pipRequested = false
            pipTransition = false
            false
        }
    }

    private fun hideSoftKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
            val token = (currentFocus ?: if (::webView.isInitialized) webView else null)?.windowToken ?: return
            imm.hideSoftInputFromWindow(token, 0)
        } catch (_: Exception) { }
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT >= 26 && pipSupported() && !isInPip()) {
            try {
                setPictureInPictureParams(buildPipParams())
            } catch (_: Exception) { }
        }
    }

    private fun pipAllowedByUser(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false

        return try {
            val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                @Suppress("DEPRECATION")
                ops.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                    android.os.Process.myUid(),
                    packageName
                )
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(
                    AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                    android.os.Process.myUid(),
                    packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
        } catch (_: Exception) {
            true
        }
    }

    private fun notifyPipResult(ok: Boolean, reason: String) {
        val q = JSONObject.quote(reason)
        js("window.onNativePipResult && window.onNativePipResult($ok, $q)")
    }

    private fun enterPipNow(allowRetry: Boolean = true) {
        if (isFinishing || isDestroyed) {
            notifyPipResult(false, "activity_closing")
            return
        }
        if (isInPip()) {
            notifyPipResult(true, "already_in_pip")
            return
        }
        if (Build.VERSION.SDK_INT < 26 || !pipSupported()) {
            Toast.makeText(this, ns().pipUnsupported, Toast.LENGTH_LONG).show()
            notifyPipResult(false, "unsupported")
            return
        }
        if (!pipAllowedByUser()) {
            Toast.makeText(this, ns().pipEnableSettings, Toast.LENGTH_LONG).show()
            openAppPipSettings()
            notifyPipResult(false, "permission_denied")
            return
        }
        updatePipParams()
        if (beginPip(fromUserGesture = true)) {
            notifyPipResult(true, "entering")
            return
        }
        if (allowRetry && !isFinishing && !isDestroyed) {
            handler.postDelayed({
                if (!isFinishing && !isDestroyed && !isInPip()) enterPipNow(allowRetry = false)
            }, 150L)
            return
        }
        Toast.makeText(this, ns().pipEnterFail, Toast.LENGTH_SHORT).show()
        notifyPipResult(false, "failed")
    }

    override fun onPictureInPictureRequested(): Boolean {
        if ((pipAuto || pendingPipOnSiteLaunch) && !pipBlocked() && !isInPip() && pipSupported() && pipAllowedByUser()) {
            pendingPipOnSiteLaunch = false
            handler.removeCallbacks(pendingPipSiteTimeoutRunnable)
            beginPip(fromUserGesture = true)
            return true
        }
        return super.onPictureInPictureRequested()
    }

    /**
     * Handles automatic PiP when leaving the app:
     * - For Bet267/Betway launches (pendingPipOnSiteLaunch), always enter PiP across API 26-36.
     * - For Home/Recents on API 26-30, enter PiP here. (API 31+ uses native setAutoEnterEnabled(true)
     *   so there is zero double-enter race or stutter.)
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isInPip() || pipBlocked() || isFinishing || isDestroyed) return
        if (pendingPipOnSiteLaunch) {
            pendingPipOnSiteLaunch = false
            handler.removeCallbacks(pendingPipSiteTimeoutRunnable)
            beginPip(fromUserGesture = false)
        } else if (pipAuto && Build.VERSION.SDK_INT < 31) {
            beginPip(fromUserGesture = false)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isInPip() || pipFrozen) {
            applyPipTransform()
            return
        }
        applySystemBars()
        if (::root.isInitialized) {
            ViewCompat.requestApplyInsets(root)
            syncSafeInsetsFromRoot()
            pushSafeInsets()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(
            isInPictureInPictureMode,
            newConfig
        )

        handler.removeCallbacks(pipTransitionTimeoutRunnable)
        pipTransition = false
        pipRequested = isInPictureInPictureMode

        if (isInPictureInPictureMode) {
            pausedAt = 0L
            pendingPipOnSiteLaunch = false
            handler.removeCallbacks(pendingPipSiteTimeoutRunnable)
            pdfDialog?.dismiss()
            hideSoftKeyboard()
            if (!pipFrozen) freezeForPip()
            pipExiting = false
            applyPipTransform()
            root.post { applyPipTransform() }
            js("window.onPipChanged && window.onPipChanged(true); window.refreshPipStatusUI && window.refreshPipStatusUI();")
        } else {
            if (pipFrozen) {
                pipExiting = true
                handler.removeCallbacks(unfreezeRunnable)
                handler.postDelayed(unfreezeRunnable, 320)
            }
            applySystemBars()
            updatePipParams()
            js("window.onPipChanged && window.onPipChanged(false); window.refreshPipStatusUI && window.refreshPipStatusUI();")
        }
    }

    // ---- Notifications ----
    private val channelId = "predictor_signals"

    /** Requests runtime permissions once on the first app launch after installation/update.
     * Android still requires the user to approve each system permission dialog. */
    private fun beginInitialPermissionFlow() {
        if (firstRunPermissionPrefs.getBoolean("complete", false) || initialPermissionFlowActive) return
        initialPermissionFlowActive = true
        if (!hasLocationPermission() && !firstRunPermissionPrefs.getBoolean("location_prompt_attempted", false)) {
            firstRunPermissionPrefs.edit().putBoolean("location_prompt_attempted", true).apply()
            setExternalUi(true)
            locationPermissionLauncher.launch(arrayOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
            ))
            return
        }
        requestInitialNotificationPermission()
    }

    private fun requestInitialNotificationPermission() {
        val needsRuntimeNotificationPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsRuntimeNotificationPermission &&
            !firstRunPermissionPrefs.getBoolean("notification_prompt_attempted", false)) {
            firstRunPermissionPrefs.edit().putBoolean("notification_prompt_attempted", true).apply()
            setExternalUi(true)
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        completeInitialPermissionFlow()
    }

    private fun completeInitialPermissionFlow() {
        firstRunPermissionPrefs.edit().putBoolean("complete", true).apply()
        initialPermissionFlowActive = false
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun permissionStatusJson(): String {
        val location = hasLocationPermission()
        val notifications = notifAllowed()
        return JSONObject().put("notifications", notifications)
            .put("location", location)
            .put("files", "system_picker")
            .put("network", true)
            .put("microphone", "not_required")
            .put("androidVersion", Build.VERSION.SDK_INT)
            .toString()
    }

    @SuppressLint("MissingPermission")
    private fun requestFreshLocation() {
        if (!hasLocationPermission()) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = object : android.location.LocationListener {
            override fun onLocationChanged(location: Location) {
                try { lm.removeUpdates(this) } catch (_: Exception) {}
                val payload = JSONObject().put("granted", true).put("available", true)
                    .put("latitude", location.latitude).put("longitude", location.longitude)
                    .put("accuracyMeters", location.accuracy.toDouble()).put("timestamp", location.time).toString()
                js("window.onNativeLocation && window.onNativeLocation(" + JSONObject.quote(payload) + ")")
            }
            @Deprecated("Deprecated by Android") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        try {
            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                .filter { try { lm.isProviderEnabled(it) } catch (_: Exception) { false } }
            if (providers.isEmpty()) {
                js("window.onNativeLocation && window.onNativeLocation(" + JSONObject.quote(locationJson()) + ")")
                return
            }
            if (Build.VERSION.SDK_INT >= 30) {
                val cancel = android.os.CancellationSignal()
                var delivered = false
                providers.forEach { provider ->
                    try {
                        lm.getCurrentLocation(provider, cancel, mainExecutor) { loc ->
                            if (loc != null && !delivered) {
                                delivered = true
                                try { cancel.cancel() } catch (_: Exception) {}
                                val payload = JSONObject().put("granted", true).put("available", true)
                                    .put("latitude", loc.latitude).put("longitude", loc.longitude)
                                    .put("accuracyMeters", loc.accuracy.toDouble()).put("timestamp", loc.time).toString()
                                js("window.onNativeLocation && window.onNativeLocation(" + JSONObject.quote(payload) + ")")
                            }
                        }
                    } catch (_: Exception) {}
                }
                handler.postDelayed({
                    if (!delivered) {
                        try { cancel.cancel() } catch (_: Exception) {}
                        js("window.onNativeLocation && window.onNativeLocation(" + JSONObject.quote(locationJson()) + ")")
                    }
                }, 15000)
            } else {
                @Suppress("DEPRECATION")
                providers.forEach { provider -> try { lm.requestSingleUpdate(provider, listener, Looper.getMainLooper()) } catch (_: Exception) {} }
                handler.postDelayed({ try { lm.removeUpdates(listener) } catch (_: Exception) {}; js("window.onNativeLocation && window.onNativeLocation(" + JSONObject.quote(locationJson()) + ")") }, 15000)
            }
        } catch (_: Exception) {
            js("window.onNativeLocation && window.onNativeLocation(" + JSONObject.quote(locationJson()) + ")")
        }
    }

    @SuppressLint("MissingPermission")
    private fun locationJson(): String {
        if (!hasLocationPermission()) return JSONObject().put("granted", false).toString()
        return try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            val candidates = providers.mapNotNull { provider ->
                try { if (lm.isProviderEnabled(provider)) lm.getLastKnownLocation(provider) else null } catch (_: Exception) { null }
            }
            val best: Location? = candidates.maxByOrNull { it.time }
            if (best == null) {
                JSONObject().put("granted", true).put("available", false).toString()
            } else {
                JSONObject().put("granted", true).put("available", true)
                    .put("latitude", best.latitude).put("longitude", best.longitude)
                    .put("accuracyMeters", best.accuracy.toDouble()).put("timestamp", best.time)
                    .toString()
            }
        } catch (_: Exception) {
            JSONObject().put("granted", true).put("available", false).toString()
        }
    }

    private fun notifAllowed(): Boolean {
        val permitted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val enabled = (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()
        return permitted && enabled
    }

    private fun openAppNotificationSettings() {
        try {
            setExternalUi(true)
            val intent = if (Build.VERSION.SDK_INT >= 26) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            }
            startActivity(intent)
        } catch (_: Exception) { setExternalUi(false) }
    }

    private fun postNotification(title: String, body: String) {
        if (!notifAllowed()) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(channelId) == null) {
            val ch = NotificationChannel(channelId, "Signal alerts", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Signal, jackpot and blue-train alerts"
            nm.createNotificationChannel(ch)
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_signal)
            .setContentTitle(title.take(80))
            .setContentText(body.take(200))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(200)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify((System.currentTimeMillis() % 100000).toInt(), n)
    }

    // ---- Vibration ----
    @Suppress("DEPRECATION")
    private fun doVibrate(pattern: String, intensityPct: Int = 100) {
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!v.hasVibrator()) return
            val parts = pattern.split(",").mapNotNull { it.trim().toLongOrNull() }.filter { it >= 0 }
            if (parts.isEmpty()) return
            val pct = intensityPct.coerceIn(10, 100)
            val durationScale = 0.35 + (pct / 100.0) * 1.15
            val hasAmp = Build.VERSION.SDK_INT >= 26 && v.hasAmplitudeControl()
            val amp = if (hasAmp) ((pct / 100.0) * 255.0).toInt().coerceIn(20, 255) else VibrationEffect.DEFAULT_AMPLITUDE

            if (parts.size == 1) {
                val dur = (parts[0] * durationScale).toLong().coerceIn(8L, 2000L)
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(dur, amp))
                else v.vibrate(dur)
            } else {
                // Web patterns are [vibrate, pause, vibrate...]; Android waveforms start with a pause
                val limited = parts.take(12)
                val timings = LongArray(limited.size + 1)
                val amps = IntArray(limited.size + 1)
                timings[0] = 0L
                amps[0] = 0
                for (i in limited.indices) {
                    val isPulse = i % 2 == 0
                    val raw = limited[i]
                    timings[i + 1] = if (isPulse && raw > 0L) {
                        (raw * durationScale).toLong().coerceIn(8L, 1200L)
                    } else {
                        raw.coerceIn(0L, 1000L)
                    }
                    amps[i + 1] = if (isPulse && timings[i + 1] > 0L) amp else 0
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    if (hasAmp) v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
                    else v.vibrate(VibrationEffect.createWaveform(timings, -1))
                } else {
                    v.vibrate(timings, -1)
                }
            }
        } catch (_: Exception) { }
    }

    // ---- Device auth ----
    private fun launchDeviceAuth() {
        if (launchingAuth) return // a phone prompt is already open
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) {
            // "nolock": the phone has no PIN/pattern/password, so the Android screen lock cannot be enforced
            webView.evaluateJavascript("window.onNativeAuthResult && window.onNativeAuthResult(false,'nolock')", null)
            Toast.makeText(this, ns().needScreenLockToast, Toast.LENGTH_LONG).show()
            return
        }
        val strings = ns()
        @Suppress("DEPRECATION")
        val intent: Intent? = km.createConfirmDeviceCredentialIntent(strings.authPromptTitle, strings.authPromptDesc)
        if (intent == null) {
            webView.evaluateJavascript("window.onNativeAuthResult && window.onNativeAuthResult(false,'nolock')", null)
        } else {
            launchingAuth = true
            updatePipParams()
            try {
                deviceAuthLauncher.launch(intent)
            } catch (_: Exception) {
                launchingAuth = false
                updatePipParams()
                webView.evaluateJavascript("window.onNativeAuthResult && window.onNativeAuthResult(false,'result')", null)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTask notification/launcher intents reuse this Activity. Do not
        // rebuild the WebView or reload index.html.
    }

    // ---- Lifecycle / auto-lock (floating PiP window and the save-file dialog do not count as "left the app") ----
    override fun onPause() {
        super.onPause()
        if (!isInPip() && !pipTransition) {
            js("window.triggerAutoBackupNow && window.triggerAutoBackupNow('background')")
        }
        // NOTE: the lock timer is NOT started here any more. onPause also fires for the notification shade,
        // system dialogs, the recents button peek, etc. Those are not "leaving the app", and they used to
        // trigger a lock / relaunch-style screen on return. The timer starts in onStop (app really hidden).
    }

    override fun onStop() {
        super.onStop()
        if (!isInPip() && !pipTransition) {
            js("window.suspendAppAudio && window.suspendAppAudio()")
        }
        // PiP window closed with its X button: the app really left, start the lock timer now
        if (!launchingAuth && !externalUi && !pendingPipOnSiteLaunch && !pipRequested && !pipTransition && !isInPip() && pausedAt == 0L) {
            pausedAt = System.currentTimeMillis()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isInPip()) {
            if (pipFrozen && !pipTransition) unfreezeFromPip()
            pipTransition = false
            pipRequested = false
            pendingPipOnSiteLaunch = false
            handler.removeCallbacks(pendingPipSiteTimeoutRunnable)
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
            updatePipParams()
        } else {
            pausedAt = 0L
        }
        runConnectivityProbe(); pushNetworkStatus(force = true)
        if (ttsOpenedSettings) {
            ttsOpenedSettings = false
            initTts(ttsPrefs.getString("engine", "") ?: "") // re-scan: user may have installed voices
        }
        if (externalUi) {
            // Returned from a permission / save dialog / settings page: same session, no lock
            setExternalUi(false); pausedAt = 0L
            applySystemBars(); pushNetworkStatus(force = true)
            return
        }
        if (launchingAuth) { launchingAuth = false; updatePipParams(); pausedAt = 0L; return }
        if (::webView.isInitialized && pausedAt > 0L) {
            // Follow the delay chosen in Settings: only lock once the app has been away at least that long.
            // 0 = "Immediately". Anything else = minutes. Coming back sooner resumes exactly where you were.
            val elapsedMs = System.currentTimeMillis() - pausedAt
            val shouldLock = windowLockTimeout <= 0 || elapsedMs >= windowLockTimeout * 60_000L
            if (shouldLock) webView.evaluateJavascript("window.lockApp && window.lockApp()", null)
            pausedAt = 0L
        }
        applySystemBars()
        pushNetworkStatus(force = true)
        js("window.refreshPipStatusUI && window.refreshPipStatusUI()")
        // If the user previously granted location, refresh a one-shot device location on resume.
        if (hasLocationPermission()) requestFreshLocation()
    }

    override fun onDestroy() {
        activeAiRequestId = ""
        aiSupportJob?.cancel()
        aiSupportJob = null
        handler.removeCallbacksAndMessages(null)
        pdfDialog?.dismiss()
        pdfDialog = null
        try {
            val cb = networkCallback
            if (cb != null) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
        } catch (_: Exception) { }
        handler.removeCallbacks(probeLoop)
        try { probeExec.shutdownNow() } catch (_: Exception) { }
        networkCallback = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        if (::webView.isInitialized) {
            try { webView.evaluateJavascript("window.suspendAppAudio && window.suspendAppAudio()", null) } catch (_: Exception) { }
            try { root.removeView(webView) } catch (_: Exception) { }
            try { webView.stopLoading() } catch (_: Exception) { }
            try { webView.destroy() } catch (_: Exception) { }
        }
        super.onDestroy()
    }
}

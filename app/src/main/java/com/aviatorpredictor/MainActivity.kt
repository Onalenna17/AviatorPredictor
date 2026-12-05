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

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private var lastBack = 0L

    // ---- UI state (persisted so it is applied before the web page has loaded) ----
    private val ui by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private fun currentLang(): String = ui.getString("appLanguage", "en") ?: "en"
    private fun ns(): NativeLocaleStrings = NativeStrings.forLang(currentLang())
    private var fullscreenOn = false
    private var pipAuto = false
    private var pipRequested = false
    private var pipTransition = false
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
        if (!isInPip()) pipRequested = false
    }
    private val pipSyncRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            if (isInPip()) {
                safeTopCss = 0f; safeRightCss = 0f; safeBottomCss = 0f; safeLeftCss = 0f
                pushSafeInsets()
                js("if(window.syncPipLayout){window.syncPipLayout();}else if(window.onPipChanged){window.onPipChanged(true);}")
            } else {
                if (::root.isInitialized) {
                    ViewCompat.requestApplyInsets(root)
                    syncSafeInsetsFromRoot()
                }
                pushSafeInsets()
                js("window.onPipChanged && window.onPipChanged(false)")
            }
        }
    }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var pdfDialog: Dialog? = null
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
        @JavascriptInterface fun enterPip() { runOnUiThread { enterPipNow() } }
        @JavascriptInterface fun setPipAutoEnter(enabled: Boolean) {
            runOnUiThread {
                pipAuto = enabled
                ui.edit().putBoolean("pipAuto", enabled).apply()
                updatePipParams()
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
        // Never hold the system splash for more than ~1.8s, even if the page is slow
        handler.postDelayed({ keepSplashScreen = false }, 1800)

        windowLockTimeout = getSharedPreferences("protection", MODE_PRIVATE).getInt("lockTimeout", 1)
        fullscreenOn = ui.getBoolean("fullscreen", false)
        if (ui.getBoolean("alwaysOnDisplay", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pipAuto = ui.getBoolean("pipAuto", false)
        themeTop = ui.getInt("themeTop", themeTop)
        themeMid = ui.getInt("themeMid", themeMid)
        themeBottom = ui.getInt("themeBottom", themeBottom)

        initTts(ttsPrefs.getString("engine", "") ?: "")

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
            if (!isInPip() && !pipTransition && right > left && bottom > top) {
                val boundsKey = "$left/$top/$right/$bottom/$pipAuto/$externalUi/$launchingAuth"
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
    private fun createWebView(): WebView = WebView(this).apply {
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        // Alerts/tones may start without a tap (sound alerts, test sound, voice)
        settings.mediaPlaybackRequiresUserGesture = false
        addJavascriptInterface(AppBridge(), "AndroidApp")
        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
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
        loadUrl("file:///android_asset/index.html")
    }

    private fun rebuildWebView() {
        if (isFinishing || isDestroyed || !::root.isInitialized) return
        try {
            val old = webView
            root.removeView(old)
            try { old.destroy() } catch (_: Exception) { }
        } catch (_: Exception) { }
        webView = createWebView()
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
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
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
        if (hasFocus) applySystemBars()
    }

    private fun setExternalUi(active: Boolean) {
        if (externalUi == active) return
        externalUi = active
        updatePipParams()
    }

    // ---- Picture-in-Picture ----
    private fun pipSupported(): Boolean =
        Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    @RequiresApi(26)
    private fun buildPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(9, 16))

        if (::root.isInitialized && root.width > 0 && root.height > 0 && !isInPip()) {
            val globalRect = android.graphics.Rect()
            if (root.getGlobalVisibleRect(globalRect) && globalRect.width() > 0 && globalRect.height() > 0) {
                val rw = globalRect.width()
                val rh = globalRect.height()
                val targetRatio = 9f / 16f
                val currentRatio = rw.toFloat() / rh.toFloat()
                val rect = if (currentRatio > targetRatio) {
                    val w = (rh * targetRatio).toInt().coerceAtLeast(1)
                    val left = globalRect.left + (rw - w) / 2
                    android.graphics.Rect(left, globalRect.top, left + w, globalRect.bottom)
                } else {
                    val h = (rw / targetRatio).toInt().coerceAtLeast(1)
                    val top = globalRect.top + (rh - h) / 2
                    android.graphics.Rect(globalRect.left, top, globalRect.right, top + h)
                }
                builder.setSourceRectHint(rect)
            }
        }

        if (Build.VERSION.SDK_INT >= 31) {
            builder.setAutoEnterEnabled(pipAuto && !externalUi && !launchingAuth)
            // WebView re-layouts on resize; cross-fade transitions avoid stretching/blinking.
            builder.setSeamlessResizeEnabled(false)
        }

        return builder.build()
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

    private fun enterPipNow() {
        if (isFinishing || isDestroyed) {
            js("window.onNativePipResult && window.onNativePipResult(false)")
            return
        }
        if (isInPip()) {
            js("window.onNativePipResult && window.onNativePipResult(true)")
            return
        }
        if (!pipSupported()) {
            Toast.makeText(
                this,
                ns().pipUnsupported,
                Toast.LENGTH_LONG
            ).show()

            js("window.onNativePipResult && window.onNativePipResult(false)")
            return
        }

        if (!pipAllowedByUser()) {
            Toast.makeText(
                this,
                ns().pipEnableSettings,
                Toast.LENGTH_LONG
            ).show()

            setExternalUi(true)
            try {
                startActivity(
                    Intent(
                        "android.settings.PICTURE_IN_PICTURE_SETTINGS",
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                setExternalUi(false)
            }
            js("window.onNativePipResult && window.onNativePipResult(false)")
            return
        }

        try {
            pdfDialog?.dismiss()
            hideSoftKeyboard()
            if (lastKeyboardCssPx != 0) {
                lastKeyboardCssPx = 0
                js("window.onNativeKeyboard && window.onNativeKeyboard(0)")
            }
            pipRequested = true
            pipTransition = true
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
            handler.postDelayed(pipTransitionTimeoutRunnable, 1500)

            val success = enterPictureInPictureMode(
                buildPipParams()
            )

            if (!success) {
                handler.removeCallbacks(pipTransitionTimeoutRunnable)
                pipRequested = false
                pipTransition = false
                Toast.makeText(this, ns().pipEnterFail, Toast.LENGTH_SHORT).show()
            }

            js("window.onNativePipResult && window.onNativePipResult($success)")

        } catch (_: Exception) {
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
            pipRequested = false
            pipTransition = false
            Toast.makeText(this, ns().pipStartFail, Toast.LENGTH_SHORT).show()
            js("window.onNativePipResult && window.onNativePipResult(false)")
        }
    }

    override fun onPictureInPictureRequested(): Boolean {
        if (pipSupported() && pipAllowedByUser() && !externalUi && !launchingAuth && !isInPip()) {
            enterPipNow()
            return true
        }
        return super.onPictureInPictureRequested()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()

        if (
            pipAuto &&
            !launchingAuth &&
            !externalUi &&
            !isInPip() &&
            !pipTransition &&
            !isFinishing &&
            !isDestroyed &&
            Build.VERSION.SDK_INT in 26..30 &&
            pipSupported() &&
            pipAllowedByUser()
        ) {
            pdfDialog?.dismiss()
            hideSoftKeyboard()
            pipRequested = true
            pipTransition = true
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
            handler.postDelayed(pipTransitionTimeoutRunnable, 1500)

            try {
                val entered = enterPictureInPictureMode(
                    buildPipParams()
                )

                if (!entered) {
                    handler.removeCallbacks(pipTransitionTimeoutRunnable)
                    pipRequested = false
                    pipTransition = false
                }

            } catch (_: Exception) {
                handler.removeCallbacks(pipTransitionTimeoutRunnable)
                pipRequested = false
                pipTransition = false
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isInPip()) {
            js("if(window.syncPipLayout){window.syncPipLayout();}else if(window.onPipChanged){window.onPipChanged(true);}")
            return
        }
        applySystemBars()
        if (::root.isInitialized) {
            ViewCompat.requestApplyInsets(root)
            syncSafeInsetsFromRoot()
            pushSafeInsets()
        }
        js("window.onPipChanged && window.onPipChanged(false)")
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
        handler.removeCallbacks(pipSyncRunnable)
        pipTransition = false
        pipRequested = isInPictureInPictureMode

        if (isInPictureInPictureMode) {
            pausedAt = 0L
            pdfDialog?.dismiss()
            hideSoftKeyboard()
            safeTopCss = 0f; safeRightCss = 0f; safeBottomCss = 0f; safeLeftCss = 0f
            if (lastKeyboardCssPx != 0) {
                lastKeyboardCssPx = 0
                js("window.onNativeKeyboard && window.onNativeKeyboard(0)")
            }
            pushSafeInsets()
        } else {
            syncSafeInsetsFromRoot()
            pushSafeInsets()
            applySystemBars()
            updatePipParams()
        }

        js("window.onPipChanged && window.onPipChanged($isInPictureInPictureMode)")
        handler.postDelayed(pipSyncRunnable, 220)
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
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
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
        // PiP window closed with its X button: the app really left, start the lock timer now
        if (!launchingAuth && !externalUi && !pipRequested && !pipTransition && !isInPip() && pausedAt == 0L) {
            pausedAt = System.currentTimeMillis()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isInPip()) {
            pipTransition = false
            pipRequested = false
            handler.removeCallbacks(pipTransitionTimeoutRunnable)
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
        // If the user previously granted location, refresh a one-shot device location on resume.
        if (hasLocationPermission()) requestFreshLocation()
    }

    override fun onDestroy() {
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
            try { root.removeView(webView) } catch (_: Exception) { }
            try { webView.stopLoading() } catch (_: Exception) { }
            try { webView.destroy() } catch (_: Exception) { }
        }
        super.onDestroy()
    }
}

package de.tossolino.erna

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Die App zeigt die Online-Anzeige im Hochformat (Handy-Ansicht der gemeinsamen Webseite). */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** Tablet (kürzere Seite ab 600 dp): Querformat, Vollbild, Bildschirm bleibt an. Handy: Hochformat. */
    private val isTablet get() = resources.configuration.smallestScreenWidthDp >= 600

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isTablet) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        web = WebView(this)
        web.setBackgroundColor(0xFF12161D.toInt())
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false   // Gassi-Video startet von selbst
        }
        web.webViewClient = object : WebViewClient() {
            // Links nach außen (z. B. Download) im Browser öffnen, die Anzeige selbst in der App
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith(Config.BASE_URL)) return false
                startActivity(Intent(Intent.ACTION_VIEW, request.url))
                return true
            }
        }
        // Dateiauswahl für die Einstellungsseite (Foto oder Video aus der Galerie)
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                }
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent.createChooser(pick, "Foto oder Video wählen"), PICK_FILE)
                    true
                } catch (_: Exception) { fileCallback = null; false }
            }
        }
        // Android 15: Inhalt nicht unter Statusleiste/Navigationsleiste zeichnen
        val frame = android.widget.FrameLayout(this)
        frame.fitsSystemWindows = true
        frame.setBackgroundColor(0xFF12161D.toInt())
        frame.addView(web)
        // Nachtmodus (nur Tablet): schwarze Fläche über der Anzeige, Antippen zeigt sie 15 Sekunden
        nightOverlay = android.view.View(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            visibility = android.view.View.GONE
            isClickable = true
            setOnClickListener { peek() }
        }
        frame.addView(nightOverlay, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)

        // Für die Einstellungsseite: App-Version anzeigen und Update von Hand anstoßen
        web.addJavascriptInterface(object {
            @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME
            @JavascriptInterface fun canSelfUpdate(): Boolean = BuildConfig.SELF_UPDATE
            /** Display-aus-Zeiten aus den gemeinsamen Einstellungen ("23:30", "07:30") */
            @JavascriptInterface fun setNightTimes(von: String, bis: String) {
                val f = minutes(von); val t = minutes(bis)
                if (f != null && t != null) runOnUiThread { Prefs.setNight(this@MainActivity, f, t); applyNight() }
            }
            @JavascriptInterface fun checkUpdate() { runOnUiThread { if (BuildConfig.SELF_UPDATE) checkAppUpdate(manual = true) } }
        }, "ErnaApp")
        // Wiederherstellen nur, wenn wirklich eine geladene Seite gespeichert war – sonst neu laden
        val restored = savedInstanceState?.let { web.restoreState(it) }
        if (restored == null || restored.size == 0) web.loadUrl(Config.BASE_URL + "?app=1")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    // ---------- Nachtmodus (Tablet) ----------
    private lateinit var nightOverlay: android.view.View
    private val nightHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var peekUntil = 0L
    private val nightTick = object : Runnable {
        override fun run() { applyNight(); nightHandler.postDelayed(this, 20_000) }
    }

    private fun minutes(hhmm: String): Int? {
        val p = hhmm.trim().split(":")
        val h = p.getOrNull(0)?.toIntOrNull() ?: return null
        val m = p.getOrNull(1)?.toIntOrNull() ?: return null
        return if (h in 0..23 && m in 0..59) h * 60 + m else null
    }

    private fun isNightTime(): Boolean {
        val c = java.util.Calendar.getInstance()
        val m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        val f = Prefs.nightFrom(this); val t = Prefs.nightTo(this)
        return if (f == t) false else if (f > t) (m >= f || m < t) else (m >= f && m < t)
    }

    /** Schwarz + kleinste Helligkeit in der Nacht, außer kurz nach einem Tipp */
    private fun applyNight() {
        if (!isTablet || !::nightOverlay.isInitialized) return
        val dark = isNightTime() && System.currentTimeMillis() >= peekUntil
        val isDark = nightOverlay.visibility == android.view.View.VISIBLE
        if (dark == isDark) return
        nightOverlay.visibility = if (dark) android.view.View.VISIBLE else android.view.View.GONE
        window.attributes = window.attributes.apply {
            screenBrightness = if (dark) android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
                               else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (dark) web.onPause() else web.onResume()   // nachts kein Video/keine Animationen
    }

    /** Antippen in der Nacht: 15 Sekunden anzeigen */
    private fun peek() {
        peekUntil = System.currentTimeMillis() + PEEK_MS
        applyNight()
        nightHandler.postDelayed({ applyNight() }, PEEK_MS + 100)
    }

    /** Tippen während der 15 Sekunden verlängert die Anzeige */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (isTablet && ::nightOverlay.isInitialized && nightOverlay.visibility != android.view.View.VISIBLE && isNightTime()) {
            peekUntil = System.currentTimeMillis() + PEEK_MS
            nightHandler.postDelayed({ applyNight() }, PEEK_MS + 100)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        if (isTablet) { nightHandler.removeCallbacks(nightTick); nightHandler.post(nightTick) }
        if (isTablet) hideSystemBars()
        web.onResume()
        if (::nightOverlay.isInitialized && nightOverlay.visibility == android.view.View.VISIBLE) web.onPause()
        RefreshWorker.refreshNow(this)   // Widgets beim Öffnen der App gleich mit aktualisieren
        if (BuildConfig.SELF_UPDATE) checkAppUpdate()   // Play-Version: Updates über den Play Store
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isTablet) hideSystemBars()
    }

    /** Vollbild auf dem Tablet: Status- und Navigationsleiste ausblenden (Wischen vom Rand holt sie kurz zurück). */
    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(android.view.WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    override fun onPause() {
        nightHandler.removeCallbacks(nightTick)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        web.destroy()
        super.onDestroy()
    }

    /** Neue App-Version? -> selbst herunterladen und installieren (Inhalte aktualisieren sich ohnehin selbst). */
    private var updateRunning = false
    /** manual = vom Knopf „Nach Update suchen“: ohne Wartezeit, mit Rückmeldung */
    private fun checkAppUpdate(manual: Boolean = false) {
        if (updateRunning) return
        updateRunning = true
        scope.launch {
            try {
                val latest = Updater.latestNewerVersion()
                if (latest == null) {
                    if (manual) Toast.makeText(this@MainActivity, "Erna ist aktuell (Version ${BuildConfig.VERSION_NAME}).", Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (!manual && !Prefs.mayTryUpdate(this@MainActivity, latest)) return@launch
                if (!Updater.canInstall(this@MainActivity)) {
                    if (!isFinishing) askInstallPermission(latest)
                    return@launch
                }
                Toast.makeText(this@MainActivity, "Erna wird auf Version $latest aktualisiert …", Toast.LENGTH_LONG).show()
                if (!Updater.downloadAndInstall(this@MainActivity, latest))
                    Toast.makeText(this@MainActivity, "Update konnte nicht geladen werden – später erneut.", Toast.LENGTH_LONG).show()
            } finally { updateRunning = false }
        }
    }

    /** Einmalig: Erlaubnis, dass Erna sich selbst aktualisieren darf. */
    private fun askInstallPermission(latest: String) {
        AlertDialog.Builder(this)
            .setTitle("Neue Erna-App $latest")
            .setMessage("Damit sich Erna künftig selbst aktualisieren kann, bitte einmalig erlauben:\n\n" +
                    "Im nächsten Fenster „Aus dieser Quelle zulassen“ einschalten und zurück zur App.")
            .setPositiveButton("Erlauben") { _, _ ->
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Später", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == PICK_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        } else {
            @Suppress("DEPRECATION")
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    companion object {
        private const val PICK_FILE = 42
        private const val PEEK_MS = 15_000L
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

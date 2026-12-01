package ma.habous.mosquetv

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var prayerLockActive = false
    private val appUrl = "file:///android_asset/web/index.html"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        wakeAndKeepTvScreenOn()
        hideSystemUI()

        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = true
        }

        webView.addJavascriptInterface(AndroidTvBridge(), "AndroidTvBridge")
        webView.webViewClient = WebViewClient()

        val launchedForAdhan = intent?.getBooleanExtra("TRIGGER_ADHAN", false) == true
        val startUrl = if (launchedForAdhan) "$appUrl?adhanTrigger=1" else appUrl
        if (launchedForAdhan) {
            pauseOtherTvMediaApps()
            prayerLockActive = true
        }
        webView.loadUrl(startUrl)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("TRIGGER_ADHAN", false)) {
            wakeAndKeepTvScreenOn()
            pauseOtherTvMediaApps()
            prayerLockActive = true
            webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('android-tv-adhan-trigger'))", null)
        }
    }

    private fun wakeAndKeepTvScreenOn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
    }

    /**
     * Immediately pauses YouTube, Netflix, IPTV, or any active Android TV media player
     * by requesting exclusive transient AudioFocus and dispatching KEYCODE_MEDIA_PAUSE.
     */
    private fun pauseOtherTvMediaApps() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(true)
                .build()
            focusRequest?.let { audioManager.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                null,
                AudioManager.STREAM_ALARM,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
            )
        }

        // Also send system MEDIA_PAUSE event for IPTV/video players that ignore AudioFocus
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
    }

    /**
     * Releases AudioFocus and returns control to the previous TV app once Adhan & Prayer finish.
     */
    private fun releaseTvToPreviousApp() {
        prayerLockActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }
        runOnUiThread {
            moveTaskToBack(true)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUI()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Prevent accidental exit during Adhan & Prayer when lock mode is active
        if (prayerLockActive && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_HOME)) {
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
            webView.evaluateJavascript("window.dispatchEvent(new KeyboardEvent('keydown', { key: 's' }))", null)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun hideSystemUI() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
    }

    inner class AndroidTvBridge {
        @JavascriptInterface
        fun scheduleDailyAdhanAlarms(scheduleJson: String) {
            val prefs = getSharedPreferences("morocco_adhan_prefs", Context.MODE_PRIVATE)
            prefs.edit().putString("last_schedule_json", scheduleJson).apply()
            AdhanAlarmReceiver.scheduleAllFromJson(applicationContext, scheduleJson)
        }

        @JavascriptInterface
        fun pauseOtherTvMedia() {
            pauseOtherTvMediaApps()
        }

        @JavascriptInterface
        fun setPrayerLockActive(locked: Boolean) {
            prayerLockActive = locked
        }

        @JavascriptInterface
        fun releaseTvToPreviousApp() {
            this@MainActivity.releaseTvToPreviousApp()
        }
    }
}

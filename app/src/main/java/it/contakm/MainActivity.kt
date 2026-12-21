package it.contakm

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowInsets
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlin.math.abs

class MainActivity : Activity(), SensorEventListener {
    private lateinit var web: WebView
    private lateinit var sm: SensorManager
    private var pendingStart = false
    @Volatile private var permsPending = false
    private var lastAz = -999f
    private var lastAzT = 0L
    private var lastLuxT = 0L
    private var insTop = 24f
    private var insBot = 0f

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#EEF4F8"))
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString = web.settings.userAgentString + " ContaKm/1.0"
        web.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String, cb: GeolocationPermissions.Callback
            ) = cb.invoke(origin, hasLoc(), false)
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) = pushInsets()
        }
        web.setOnApplyWindowInsetsListener { _, ins ->
            val d = resources.displayMetrics.density
            if (Build.VERSION.SDK_INT >= 30) {
                val i = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                insTop = i.top / d; insBot = i.bottom / d
            } else {
                @Suppress("DEPRECATION")
                run { insTop = ins.systemWindowInsetTop / d; insBot = ins.systemWindowInsetBottom / d }
            }
            pushInsets()
            ins
        }
        web.addJavascriptInterface(Bridge(), "Android")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
        if (!hasLoc()) askPerms()
    }

    private fun pushInsets() =
        web.evaluateJavascript("window.setInsets&&setInsets($insTop,$insBot)", null)

    private fun hasLoc() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askPerms() {
        permsPending = true
        val p = arrayListOf(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        permsPending = false
        web.evaluateJavascript("window.initPos&&initPos()", null)
        if (pendingStart && hasLoc()) { pendingStart = false; startTrack() }
    }

    private fun startTrack() {
        Tracker.begin()
        startForegroundService(Intent(this, TrackerService::class.java))
        web.evaluateJavascript("window.onStarted&&onStarted()", null)
    }

    override fun onResume() {
        super.onResume()
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onPause() {
        sm.unregisterListener(this)
        super.onPause()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val now = System.currentTimeMillis()
        if (e.sensor.type == Sensor.TYPE_LIGHT) {
            if (now - lastLuxT > 1000) {
                lastLuxT = now
                web.evaluateJavascript("window.onLux&&onLux(${e.values[0]})", null)
            }
            return
        }
        val r = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(r, e.values)
        val m = if (abs(r[8]) > 0.7f) r else FloatArray(9).also {
            SensorManager.remapCoordinateSystem(r, SensorManager.AXIS_X, SensorManager.AXIS_Z, it)
        }
        val o = FloatArray(3)
        SensorManager.getOrientation(m, o)
        var az = Math.toDegrees(o[0].toDouble()).toFloat()
        if (az < 0) az += 360f
        if (now - lastAzT > 100 && abs(az - lastAz) >= 2f) {
            lastAz = az; lastAzT = now
            web.evaluateJavascript("window.onHeading&&onHeading($az)", null)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.onBack?window.onBack():false") {
            if (it != "true") moveTaskToBack(true)   // l'app resta attiva e continua a registrare
        }
    }

    inner class Bridge {
        @JavascriptInterface fun start(): String {
            if (!hasLoc()) { pendingStart = true; runOnUiThread { askPerms() }; return "perm" }
            Tracker.begin()
            runOnUiThread { startForegroundService(Intent(this@MainActivity, TrackerService::class.java)) }
            return "ok"
        }
        @JavascriptInterface fun stop() {
            Tracker.finish()
            runOnUiThread { stopService(Intent(this@MainActivity, TrackerService::class.java)) }
        }
        @JavascriptInterface fun state(): String = Tracker.stateJson()
        @JavascriptInterface fun points(from: Int): String = Tracker.pointsJson(from)
        @JavascriptInterface fun hasPerm(): Boolean = hasLoc()
        @JavascriptInterface fun permsPending(): Boolean = permsPending
        @JavascriptInterface fun vibrate(ms: Int) {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        }
        @JavascriptInterface fun setDark(dark: Boolean) = runOnUiThread {
            if (Build.VERSION.SDK_INT >= 30) {
                val f = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                window.insetsController?.setSystemBarsAppearance(if (dark) 0 else f, f)
            } else {
                var f = window.decorView.systemUiVisibility
                f = if (dark) f and 0x2000.inv() else f or 0x2000
                window.decorView.systemUiVisibility = f
            }
        }
    }
}

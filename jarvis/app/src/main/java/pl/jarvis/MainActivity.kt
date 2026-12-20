package pl.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS), 1)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "Jarvis")
        web.loadUrl("file:///android_asset/index.html")
        setContentView(web)
    }

    inner class Bridge {
        private val p get() = getSharedPreferences("j", 0)
        @JavascriptInterface fun ask(q: String) {
            Thread {
                val r = Commands.handle(applicationContext, q)
                runOnUiThread { web.evaluateJavascript("onReply(" + JSONObject.quote(r) + ")", null); Commands.speak(applicationContext, r) }
            }.start()
        }
        @JavascriptInterface fun setKey(k: String) { p.edit().putString("key", k.trim()).apply() }
        @JavascriptInterface fun hasKey(): Boolean = !p.getString("key", "").isNullOrBlank()
        @JavascriptInterface fun setVoice(v: Boolean) { p.edit().putBoolean("voice", v).apply() }
        @JavascriptInterface fun getVoice(): Boolean = p.getBoolean("voice", true)
        @JavascriptInterface fun listenBg(on: Boolean) {
            val i = Intent(this@MainActivity, JarvisService::class.java)
            if (on) startForegroundService(i) else stopService(i)
        }
        @JavascriptInterface fun openAccessibility() { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        @JavascriptInterface fun openOverlay() { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
    }
}

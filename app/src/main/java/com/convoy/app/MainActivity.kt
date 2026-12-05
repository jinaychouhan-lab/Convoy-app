package com.convoy.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader

/**
 * The phone app: the CONVOY web app (in assets/www) running full-screen,
 * plus a small JavaScript bridge ("ConvoyNative") to the native side and the car.
 */
class MainActivity : Activity() {

    private lateinit var web: WebView
    private var pendingMic: PermissionRequest? = null
    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null

    private companion object {
        const val HOST = "appassets.androidplatform.net"
        const val REQ_START = 1
        const val REQ_MIC = 2
        const val REQ_GEO = 3
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Audio.init(this)

        val loader = WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web = WebView(this)
        web.setBackgroundColor(0xFF0B0C0E.toInt())
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setGeolocationEnabled(true)
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
        }
        web.addJavascriptInterface(Bridge(), "ConvoyNative")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == HOST || !request.isForMainFrame) return false
                openExternal(url)
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                        if (granted(Manifest.permission.RECORD_AUDIO)) {
                            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                        } else {
                            pendingMic = request
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                        }
                    } else request.deny()
                }
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) callback.invoke(origin, true, false)
                else {
                    pendingGeo = origin to callback
                    requestPermissions(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                        REQ_GEO
                    )
                }
            }
        }

        ConvoyStore.webSink = { js -> web.evaluateJavascript(js, null) }
        web.loadUrl("https://$HOST/assets/www/index.html")
        askPermissions()
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun askPermissions() {
        val want = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= 33) want.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = want.filter { !granted(it) }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQ_START)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_MIC -> {
                val req = pendingMic ?: return
                pendingMic = null
                if (granted(Manifest.permission.RECORD_AUDIO)) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                else req.deny()
            }
            REQ_GEO -> {
                val (origin, cb) = pendingGeo ?: return
                pendingGeo = null
                cb.invoke(origin, granted(Manifest.permission.ACCESS_FINE_LOCATION), false)
            }
        }
        // Permissions changed: let the web app restart its trip service with the new rights.
        web.evaluateJavascript("window.convoyPermsChanged&&window.convoyPermsChanged()", null)
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { /* no app can open it */ }
    }

    /** Back button keeps the trip running instead of closing it. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        moveTaskToBack(true)
    }

    override fun onDestroy() {
        ConvoyStore.webSink = null
        ConvoyStore.clear()
        web.destroy()
        super.onDestroy()
    }

    /** Methods the web app can call as window.ConvoyNative.*  (they run on a background thread). */
    inner class Bridge {
        @JavascriptInterface fun publish(json: String) = ConvoyStore.publish(json)

        @JavascriptInterface fun event(text: String) = ConvoyStore.event(text)

        @JavascriptInterface fun speak(text: String) = Audio.speak(text)

        @JavascriptInterface fun playClip(mime: String, b64: String) = Audio.playClip(mime, b64)

        @JavascriptInterface fun startTrip(code: String, title: String, gps: Boolean) {
            ConvoyService.start(this@MainActivity, code, title, gps)
        }

        @JavascriptInterface fun stopTrip() {
            ConvoyService.stop(this@MainActivity)
            ConvoyStore.clear()
        }

        @JavascriptInterface fun keepAwake(on: Boolean) {
            runOnUiThread {
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        @JavascriptInterface fun share(text: String) {
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                try { startActivity(Intent.createChooser(send, "Invite to CONVOY.")) } catch (e: Exception) {}
            }
        }

        @JavascriptInterface fun hasPermissions(): String =
            "{\"location\":${ConvoyService.hasLocation(this@MainActivity)},\"mic\":${ConvoyService.hasMic(this@MainActivity)}}"
    }
}

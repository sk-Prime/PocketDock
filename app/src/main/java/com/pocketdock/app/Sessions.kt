package com.pocketdock.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.*
import androidx.compose.runtime.mutableStateListOf
import androidx.webkit.WebViewAssetLoader

/** Open tabs, most recent first. At most 5 WebViews stay alive. */
class Sessions(private val activity: Activity) {
    val open = mutableStateListOf<MiniApp>()
    val thumbs = mutableMapOf<String, Bitmap>()
    private val views = mutableMapOf<String, WebView>()

    fun show(app: MiniApp) {
        open.removeAll { it.id == app.id }
        open.add(0, app)
        open.drop(5).forEach { release(it.id) }
    }

    fun view(app: MiniApp): WebView = views.getOrPut(app.id) { create(app) }

    private fun create(app: MiniApp): WebView {
        val host = "${app.id}.appassets.androidplatform.net"
        val loader = WebViewAssetLoader.Builder().setDomain(host)
            .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(activity, app.dir))
            .build()
        return WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) =
                    loader.shouldInterceptRequest(r.url)

                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (r.url.host == host) return false
                    if (r.hasGesture() && r.url.scheme in listOf("http", "https")) {
                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                    }
                    return true
                }
            }
            // Deny camera, microphone and location until permission consent is built
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) =
                    cb.invoke(origin, false, false)
            }
            loadUrl("https://$host/${app.entry}")
        }
    }

    fun snapshot(app: MiniApp) {
        val v = views[app.id] ?: return
        if (v.width == 0 || v.height == 0) return
        val bitmap = Bitmap.createBitmap(v.width / 3, v.height / 3, Bitmap.Config.RGB_565)
        Canvas(bitmap).apply { scale(1f / 3, 1f / 3); translate(-v.scrollX.toFloat(), -v.scrollY.toFloat()); v.draw(this) }
        thumbs[app.id] = bitmap
    }

    private fun release(id: String) { views.remove(id)?.destroy() }

    fun close(app: MiniApp) {
        release(app.id)
        thumbs.remove(app.id)
        open.removeAll { it.id == app.id }
    }
}

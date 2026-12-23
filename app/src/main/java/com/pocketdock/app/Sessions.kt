package com.pocketdock.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.*
import androidx.compose.runtime.mutableStateListOf
import androidx.webkit.WebViewAssetLoader
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

/** Open tabs, most recent first. At most 5 WebViews stay alive. */
class Sessions(private val activity: Activity, private val prefsUi: Prefs) {
    val open = mutableStateListOf<MiniApp>()
    val thumbs = mutableMapOf<String, Bitmap>()
    private val views = mutableMapOf<String, WebView>()
    private val terms = mutableMapOf<String, Term>()
    private val prefs = activity.getSharedPreferences("perm", 0)
    private val lock = Any()

    init { KeepAlive.stopAll = { closeAll() } }
    fun closeAll() = open.toList().forEach { close(it) }

    fun granted(id: String): Set<String> = prefs.getStringSet("ok_$id", null).orEmpty()
    fun needsConsent(app: MiniApp) = app.permissions != prefs.getStringSet("asked_${app.id}", null).orEmpty()
    fun consent(app: MiniApp, allowed: Set<String>) {
        prefs.edit().putStringSet("asked_${app.id}", app.permissions).putStringSet("ok_${app.id}", allowed).apply()
        val android = mutableListOf<String>()
        if ("location" in allowed) android += listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION")
        if ("camera" in allowed) android += "android.permission.CAMERA"
        if ("microphone" in allowed) android += "android.permission.RECORD_AUDIO"
        if (android.isNotEmpty()) activity.requestPermissions(android.toTypedArray(), 1)
    }

    private fun term(app: MiniApp): Term = synchronized(lock) {
        terms.getOrPut(app.id) {
            activity.startForegroundService(Intent(activity, KeepAlive::class.java))
            val style = termStyle(activity, prefsUi)
            val distro = prefsUi.linuxDistro
            if (app.type == "shell") return@getOrPut Term(activity, null, emptyMap(), 0, style = style, distro = distro)
            val port = ServerSocket(0).use { it.localPort }
            val base = "/apps/${app.id}"
            val j = app.json
            val setup = when (j.optString("runtime")) {
                "python" -> when (distro) {
                    "ubuntu", "debian" -> "{ command -v python3 || { apt-get update && apt-get install -y python3 python3-pip python3-venv; }; } && { [ -x $base/env/bin/python ] || python3 -m venv $base/env; } && . $base/env/bin/activate"
                    "arch" -> "{ command -v python3 || { pacman -Sy --noconfirm python python-pip; }; } && { [ -x $base/env/bin/python ] || python3 -m venv $base/env; } && . $base/env/bin/activate"
                    else -> "{ command -v python3 || apk add python3 py3-pip; } && { [ -x $base/env/bin/python ] || python3 -m venv $base/env; } && . $base/env/bin/activate"
                }
                "node" -> when (distro) {
                    "ubuntu", "debian" -> "{ command -v node || { apt-get update && apt-get install -y nodejs npm; }; }"
                    "arch" -> "{ command -v node || { pacman -Sy --noconfirm nodejs npm; }; }"
                    else -> "{ command -v node || apk add nodejs npm; }"
                }
                else -> "true"
            }
            val install = j.optString("install").ifBlank { "true" }
            val script = "mkdir -p $base/data && cd $base/code && $setup && " +
                "{ [ -f $base/installed ] || { ( $install\n ) && touch $base/installed; }; } && {\n${j.getString("start")}\n}"
            val logs = File(activity.filesDir, "apps/${app.id}/logs").apply { mkdirs() }
            logs.listFiles().orEmpty().sortedBy { it.name }.dropLast(4).forEach { it.delete() }
            Term(activity, script, mapOf(
                "PORT" to "$port", "HOST" to "127.0.0.1", "APP_DATA" to "$base/data",
                "APP_TOKEN" to UUID.randomUUID().toString()
            ), port, File(logs, "${System.currentTimeMillis()}.log"), style, distro)
        }
    }

    fun show(app: MiniApp) {
        open.removeAll { it.id == app.id }
        open.add(0, app)
        open.drop(5).forEach { release(it.id) }
    }

    fun view(app: MiniApp, log: Boolean): WebView {
        if (app.type == "cli" || app.type == "shell" || (app.type == "server" && log)) return term(app).view
        synchronized(lock) { views[app.id] }?.let { return it }
        return create(app)
    }

    private fun create(app: MiniApp): WebView {
        synchronized(lock) { views[app.id] }?.let { return it }
        val host = "${app.id}.appassets.androidplatform.net"
        val loader = WebViewAssetLoader.Builder().setDomain(host)
            .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(activity, app.dir))
            .build()
        val server = if (app.type == "server") term(app) else null
        val web = WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    val own = if (server == null) r.url.host == host
                        else r.url.host == "127.0.0.1" && r.url.port == server.port
                    val net = "internet" in granted(app.id)
                    if (!own) {
                        return if (net || r.url.scheme in listOf("data", "blob")) null
                        else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                    }
                    if (server != null) return null
                    return loader.shouldInterceptRequest(r.url)?.also {
                        if (!net) it.responseHeaders = mapOf("Content-Security-Policy" to "connect-src 'self' data: blob:")
                    }
                }

                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (server == null && r.url.host == host) return false
                    if (server != null && r.url.host == "127.0.0.1" && r.url.port == server.port) return false
                    if (r.hasGesture() && r.url.scheme in listOf("http", "https")) {
                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                    }
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    val ok = request.resources.filter {
                        (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && "camera" in granted(app.id)) ||
                        (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && "microphone" in granted(app.id))
                    }
                    val from = request.origin.host
                    if (ok.isNotEmpty() && (from == host || from == "127.0.0.1")) request.grant(ok.toTypedArray())
                    else request.deny()
                }
                override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) =
                    cb.invoke(origin, "location" in granted(app.id) && (host in origin || "127.0.0.1" in origin), false)
            }
        }
        synchronized(lock) {
            val existing = views[app.id]
            if (existing != null) {
                web.destroy()
                return existing
            }
            views[app.id] = web
        }
        if (server == null) {
            web.loadUrl("https://$host/${app.entry}")
        } else {
            web.loadData("Starting. Tap Log to watch progress.", "text/plain", "utf-8")
            thread {
                while (server.alive && synchronized(lock) { views[app.id] === web }) {
                    if (runCatching { Socket("127.0.0.1", server.port).close() }.isSuccess) {
                        web.post {
                            if (synchronized(lock) { views[app.id] === web }) {
                                web.loadUrl("http://127.0.0.1:${server.port}/")
                            }
                        }
                        break
                    }
                    Thread.sleep(700)
                }
            }
        }
        return web
    }

    fun snapshot(app: MiniApp) {
        val v = synchronized(lock) { views[app.id] ?: terms[app.id]?.view } ?: return
        if (v.width == 0 || v.height == 0) return
        val bitmap = Bitmap.createBitmap(v.width / 3, v.height / 3, Bitmap.Config.RGB_565)
        Canvas(bitmap).apply { scale(1f / 3, 1f / 3); translate(-v.scrollX.toFloat(), -v.scrollY.toFloat()); v.draw(this) }
        thumbs[app.id] = bitmap
    }

    private fun release(id: String) { synchronized(lock) { views.remove(id) }?.destroy() }

    fun close(app: MiniApp) {
        release(app.id)
        val term = synchronized(lock) { terms.remove(app.id) }
        term?.close()
        val empty = synchronized(lock) { terms.isEmpty() }
        if (empty) activity.stopService(Intent(activity, KeepAlive::class.java))
        thumbs.remove(app.id)
        open.removeAll { it.id == app.id }
    }
}

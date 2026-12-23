package com.pocketdock.app

import android.content.Context
import android.webkit.WebResourceResponse
import android.webkit.WebView
import org.json.JSONObject

/** The current theme, offered to app pages under /_dock/. Apps may ignore it. */
object DockStyle {
    private var theme = JSONObject()
    private var version = 0
    val views = mutableSetOf<WebView>()

    fun update(value: JSONObject) {
        if (value.toString() == theme.toString()) return
        theme = value
        version++
        views.forEach { apply(it) }
    }

    /** Sets window.dockTheme, reloads dock.css and fires "dockthemechange". */
    fun apply(v: WebView) = v.evaluateJavascript(
        "(function(){window.dockTheme=$theme;" +
        "document.querySelectorAll('link[href*=\"_dock/dock.css\"]').forEach(function(l){l.href='/_dock/dock.css?v=$version'});" +
        "window.dispatchEvent(new CustomEvent('dockthemechange',{detail:window.dockTheme}))})()", null)

    private fun variables(): String {
        val colors = theme.optJSONObject("colors") ?: return ""
        val lines = colors.keys().asSequence().joinToString("") { "--dock-$it:${colors.getString(it)};" }
        return "\n:root{${lines}color-scheme:${if (theme.optBoolean("dark")) "dark" else "light"};}\n"
    }

    /** Answers a /_dock/ request, or null if there is no such file. Call from any thread. */
    fun response(context: Context, path: String): WebResourceResponse? {
        val (type, body) = when (path) {
            "/_dock/dock.css" -> "text/css" to
                context.assets.open("dock/dock.css").use { it.readBytes().decodeToString() } + variables()
            "/_dock/theme.json" -> "application/json" to theme.toString()
            else -> return null
        }
        return WebResourceResponse(type, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), body.byteInputStream())
    }
}

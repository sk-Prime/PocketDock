@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.pocketdock.app

import android.app.Activity
import android.content.Context
import android.view.View
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val accents = mapOf(
    "Indigo" to Color(0xFF4F5BD5), "Teal" to Color(0xFF00897B), "Sunset" to Color(0xFFE8590C),
    "Rose" to Color(0xFFD6336C), "Forest" to Color(0xFF2F7D32)
)

val textColors = mapOf(
    "White" to Color.White, "Black" to Color.Black, "Green" to Color(0xFF4ADE80),
    "Amber" to Color(0xFFFFB000), "Cyan" to Color(0xFF22D3EE)
)

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    var accent by mutableStateOf(p.getString("accent", "Indigo")!!)
        private set
    var mode by mutableStateOf(p.getString("mode", "System")!!)
        private set
    var iconSize by mutableStateOf(p.getInt("icon", 60))
        private set
    var shellText by mutableStateOf(p.getString("shellText", "Auto")!!)
        private set
    var shellBg by mutableStateOf(p.getString("shellBg", "Black")!!)
        private set
    var shellSize by mutableStateOf(p.getInt("shellSize", 13))
        private set
    var keys by mutableStateOf(p.getBoolean("keys", true))
        private set
    fun shell(text: String = shellText, bg: String = shellBg, size: Int = shellSize, keys: Boolean = this.keys) {
        shellText = text; shellBg = bg; shellSize = size; this.keys = keys
        p.edit().putString("shellText", text).putString("shellBg", bg).putInt("shellSize", size).putBoolean("keys", keys).apply()
    }
    fun save(accent: String = this.accent, mode: String = this.mode, iconSize: Int = this.iconSize) {
        this.accent = accent; this.mode = mode; this.iconSize = iconSize
        p.edit().putString("accent", accent).putString("mode", mode).putInt("icon", iconSize).apply()
    }
}

@Composable
fun DockTheme(activity: Activity, prefs: Prefs, content: @Composable () -> Unit) {
    val dark = prefs.mode == "Dark" || prefs.mode == "AMOLED" || (prefs.mode == "System" && isSystemInDarkTheme())
    val accent = accents[prefs.accent] ?: accents.getValue("Indigo")
    val primary = if (dark) lerp(accent, Color.White, 0.4f) else accent
    val bg = when {
        prefs.mode == "AMOLED" -> Color.Black
        dark -> lerp(Color(0xFF121216), accent, 0.06f)
        else -> lerp(Color.White, accent, 0.04f)
    }
    val tint = lerp(bg, accent, if (dark) 0.3f else 0.16f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    SideEffect {
        @Suppress("DEPRECATION")
        activity.window.run {
            statusBarColor = bg.toArgb()
            navigationBarColor = bg.toArgb()
            decorView.systemUiVisibility = if (dark) 0
            else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }
    fun Color.hex() = "#%06X".format(toArgb() and 0xFFFFFF)
    val shellBg = when (prefs.shellBg) { "Gray" -> Color(0xFF22242A); "Theme" -> bg; "White" -> Color.White; else -> Color.Black }
    val light = shellBg.red + shellBg.green + shellBg.blue > 1.5f
    val picked = textColors[prefs.shellText]
    val shellFg = if (picked == null || picked == shellBg) { if (light) Color.Black else Color.White } else picked
    val style = org.json.JSONObject(mapOf(
        "bg" to shellBg.hex(), "fg" to shellFg.hex(), "bar" to lerp(bg, accent, 0.12f).hex(),
        "on" to (if (dark) Color.White else Color.Black).hex(), "ac" to primary.hex(),
        "size" to prefs.shellSize, "keys" to prefs.keys
    )).toString()
    val text = if (dark) Color(0xFFECECF1) else Color(0xFF1B1B21)
    val appTheme = org.json.JSONObject()
        .put("dark", dark).put("accent", prefs.accent).put("mode", prefs.mode)
        .put("colors", org.json.JSONObject(mapOf(
            "bg" to bg.hex(), "surface" to lerp(bg, accent, 0.08f).hex(), "text" to text.hex(),
            "muted" to lerp(text, bg, 0.35f).hex(), "border" to lerp(bg, text, 0.18f).hex(),
            "primary" to primary.hex(), "on-primary" to (if (dark) "#000000" else "#FFFFFF"),
            "tint" to tint.hex(), "danger" to (if (dark) "#D9534F" else "#C62828")
        )))
    SideEffect {
        DockStyle.update(appTheme)
        TermStyle.toggleKeys = { prefs.shell(keys = !prefs.keys) }
        TermStyle.update(style)
    }
    MaterialTheme(
        colorScheme = base.copy(
            primary = primary, onPrimary = if (dark) Color.Black else Color.White,
            primaryContainer = tint, secondaryContainer = tint,
            background = bg, surface = bg, surfaceContainer = lerp(bg, accent, 0.08f),
            surfaceContainerHighest = lerp(bg, accent, 0.12f), surfaceContainerHigh = lerp(bg, accent, 0.1f)
        ),
        content = content
    )
}

@Composable
fun SettingsScreen(prefs: Prefs, openEnvironment: () -> Unit, stopAll: () -> Unit) {
    @Composable
    fun choice(title: String, options: List<String>, selected: String, pick: (String) -> Unit) {
        Text(title, color = MaterialTheme.colorScheme.primary)
        options.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { FilterChip(it == selected, { pick(it) }, { Text(it) }) }
            }
        }
    }
    val sizes = mapOf("Small" to 48, "Medium" to 60, "Large" to 72)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(10.dp)) {
        Text("Settings", fontSize = 28.sp)
        choice("Color", accents.keys.toList(), prefs.accent) { prefs.save(accent = it) }
        choice("Appearance", listOf("System", "Light", "Dark", "AMOLED"), prefs.mode) { prefs.save(mode = it) }
        choice("Icon size", sizes.keys.toList(), sizes.entries.firstOrNull { it.value == prefs.iconSize }?.key ?: "") {
            prefs.save(iconSize = sizes.getValue(it))
        }
        HorizontalDivider()
        Text("Shell", fontSize = 22.sp)
        choice("Text color", listOf("Auto") + textColors.keys, prefs.shellText) { prefs.shell(text = it) }
        choice("Background", listOf("Black", "Gray", "Theme", "White"), prefs.shellBg) { prefs.shell(bg = it) }
        val fonts = mapOf("11" to 11, "13" to 13, "16" to 16, "19" to 19)
        choice("Font size", fonts.keys.toList(), prefs.shellSize.toString()) { prefs.shell(size = fonts.getValue(it)) }
        choice("Key bar", listOf("Show", "Hide"), if (prefs.keys) "Show" else "Hide") { prefs.shell(keys = it == "Show") }
        HorizontalDivider()
        OutlinedButton(onClick = openEnvironment) { Text("Linux environment") }
        OutlinedButton(onClick = stopAll) { Text("Stop all apps") }
    }
}

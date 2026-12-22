@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.pocketdock.app

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val accents = mapOf(
    "Indigo" to Color(0xFF4F5BD5), "Teal" to Color(0xFF00897B), "Sunset" to Color(0xFFE8590C),
    "Rose" to Color(0xFFD6336C), "Forest" to Color(0xFF2F7D32)
)

data class TermStyle(val bg: String, val fg: String, val btn: String, val border: String, val cursor: String, val showKeys: Boolean)

fun termStyle(context: Context, prefs: Prefs): TermStyle {
    val night = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    val dark = prefs.mode == "Dark" || prefs.mode == "AMOLED" || (prefs.mode == "System" && night)
    val accent = accents[prefs.accent] ?: accents.getValue("Indigo")
    val primary = if (dark) lerp(accent, Color.White, 0.4f) else accent
    val bg = when {
        prefs.mode == "AMOLED" -> Color.Black
        dark -> lerp(Color(0xFF121216), accent, 0.06f)
        else -> lerp(Color.White, accent, 0.04f)
    }
    val btn = lerp(bg, accent, if (dark) 0.18f else 0.10f)
    val border = lerp(bg, accent, if (dark) 0.35f else 0.22f)
    val fg = if (dark) Color(0xFFECECF1) else Color(0xFF1A1A1A)
    fun Color.hex() = "#%06X".format(0xFFFFFF and toArgb())
    return TermStyle(bg.hex(), fg.hex(), btn.hex(), border.hex(), primary.hex(), prefs.showShellKeys)
}

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    var accent by mutableStateOf(p.getString("accent", "Indigo")!!)
        private set
    var mode by mutableStateOf(p.getString("mode", "System")!!)
        private set
    var iconSize by mutableStateOf(p.getInt("icon", 60))
        private set
    var showShellKeys by mutableStateOf(p.getBoolean("shellKeys", true))
        private set
    var linuxDistro by mutableStateOf(p.getString("distro", "alpine")!!)
        private set
    fun save(accent: String = this.accent, mode: String = this.mode, iconSize: Int = this.iconSize, showShellKeys: Boolean = this.showShellKeys, linuxDistro: String = this.linuxDistro) {
        this.accent = accent; this.mode = mode; this.iconSize = iconSize; this.showShellKeys = showShellKeys; this.linuxDistro = linuxDistro
        p.edit().putString("accent", accent).putString("mode", mode).putInt("icon", iconSize).putBoolean("shellKeys", showShellKeys).putString("distro", linuxDistro).apply()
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
    val ctx = LocalContext.current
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
        choice("Linux distro", listOf("alpine", "ubuntu", "debian", "arch"), prefs.linuxDistro) {
            prefs.save(linuxDistro = it)
            Toast.makeText(ctx, "Applies on reset/reinstall of Linux environment", Toast.LENGTH_SHORT).show()
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Show shell keys")
            Switch(prefs.showShellKeys, {
                prefs.save(showShellKeys = it)
                Toast.makeText(ctx, "Restart the app to apply", Toast.LENGTH_SHORT).show()
            })
        }
        HorizontalDivider()
        OutlinedButton(onClick = openEnvironment) { Text("Linux environment") }
        OutlinedButton(onClick = stopAll) { Text("Stop all apps") }
    }
}

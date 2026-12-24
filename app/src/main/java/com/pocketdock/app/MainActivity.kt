@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.pocketdock.app

import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import java.io.File
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = Prefs(this)
        setTheme(launchTheme(prefs.mode))
        super.onCreate(savedInstanceState)
        val store = AppStore(this).apply { installDefaultApp() }
        val sessions = Sessions(this)
        setContent {
            // Android 13+ remembers this for the next launch, before our code runs
            LaunchedEffect(prefs.mode) {
                if (Build.VERSION.SDK_INT >= 33) splashScreen.setSplashScreenTheme(launchTheme(prefs.mode))
            }
            DockTheme(this, prefs) { Surface(Modifier.fillMaxSize()) { Dock(store, sessions, prefs) } }
        }
    }

    private fun launchTheme(mode: String) = when (mode) {
        "Light" -> R.style.Dock_Light
        "Dark" -> R.style.Dock_Dark
        "AMOLED" -> R.style.Dock_Amoled
        else -> R.style.Dock
    }

    @Composable
    private fun Dock(store: AppStore, sessions: Sessions, prefs: Prefs) {
        var apps by remember { mutableStateOf(store.list()) }
        var current by remember { mutableStateOf<MiniApp?>(null) }
        var recents by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf<MiniApp?>(null) }
        var log by remember { mutableStateOf(false) }
        var env by remember { mutableStateOf(false) }
        var settings by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf("") }
        val folders = remember { Folders(this, store) }
        var adding by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf<String?>(null) }
        var syncing by remember { mutableStateOf(false) }
        var linked by remember { mutableStateOf(folders.list()) }
        fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        /** Runs slow work off the main thread. A label shows a blocking progress window. */
        fun <T> background(label: String?, work: () -> T, done: (T) -> Unit) {
            if (label != null) busy = label
            thread {
                val result = runCatching(work)
                runOnUiThread {
                    if (label != null) busy = null
                    apps = store.list()
                    result.onSuccess(done).onFailure { toast("Failed: ${it.message}") }
                }
            }
        }
        fun closeIds(ids: List<String>) {
            sessions.open.filter { it.id in ids }.forEach { sessions.close(it) }
        }
        fun rescan(label: String?) = background(label, { folders.rescan() }) { r ->
            closeIds(r.changed)
            if (r.errors.isNotEmpty()) toast(r.errors.joinToString("\n"))
        }
        // Pick up apps added to linked folders since last time
        LaunchedEffect(Unit) { if (linked.isNotEmpty()) rescan(null) }
        SideEffect { if (current != null && sessions.open.none { it.id == current?.id }) current = null }
        // The window shows through while the keyboard slides, so match it to what is on screen
        val page = MaterialTheme.colorScheme.background.toArgb()
        val terminal = current?.type in listOf("shell", "cli") || (log && current?.type == "server")
        SideEffect {
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (terminal) TermStyle.color() else page))
        }
        EnvMenu(this, env, { sessions.closeAll(); current = null }) { env = false }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            background("Importing…", { contentResolver.openInputStream(uri)!!.use { store.install(it) } }) { id ->
                closeIds(listOf(id))
            }
        }
        val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching { folders.add(uri) }
                .onSuccess { linked = folders.list(); rescan("Scanning folder…") }
                .onFailure { toast("Could not use folder: ${it.message}") }
        }
        fun open(app: MiniApp) { sessions.show(app); log = false; current = app; recents = false; settings = false }
        fun proceed(app: MiniApp) { if (sessions.needsConsent(app)) deleting = app else open(app) }
        fun launch(app: MiniApp) {
            val latest = apps.firstOrNull { it.id == app.id } ?: app
            if (!folders.linked(latest.id)) return proceed(latest)
            if (syncing) return
            // A linked app picks up folder edits each time it is opened
            syncing = true
            thread {
                val result = runCatching { folders.sync(latest.id) }
                runOnUiThread {
                    syncing = false
                    apps = store.list()
                    result.onFailure { toast("Using the last copy: ${it.message}") }
                    if (result.getOrDefault(false)) closeIds(listOf(latest.id))
                    proceed(apps.firstOrNull { it.id == latest.id } ?: latest)
                }
            }
        }
        fun leave() { current?.let { sessions.snapshot(it) }; current = null }

        BackHandler(enabled = settings || recents || current != null) {
            val web = current?.let { sessions.view(it, log) }
            if (settings) settings = false
            else if (recents) recents = false
            else if (web?.canGoBack() == true) web.goBack()
            else leave()
        }

        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val app = current
                if (settings) {
                    SettingsScreen(prefs, { env = true }, { sessions.closeAll() })
                } else if (recents) {
                    if (sessions.open.isEmpty()) Text("No open apps", Modifier.align(Alignment.Center))
                    else TextButton(onClick = { sessions.closeAll() }, Modifier.align(Alignment.BottomCenter)) { Text("Close all") }
                    LazyRow(
                        Modifier.align(Alignment.Center), contentPadding = PaddingValues(24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(sessions.open, key = { it.id }) { a ->
                            var drag by remember { mutableStateOf(0f) }
                            Card(onClick = { launch(a) }, modifier = Modifier.width(220.dp).pointerInput(a.id) {
                                detectVerticalDragGestures(
                                    onDragStart = { drag = 0f },
                                    onDragEnd = { if (drag < -150f) sessions.close(a) }
                                ) { _, dy -> drag += dy }
                            }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(a.title, Modifier.weight(1f).padding(12.dp), maxLines = 1)
                                    TextButton(onClick = { sessions.close(a) }) { Text("✕") }
                                }
                                val thumb = sessions.thumbs[a.id]
                                if (thumb != null) Image(thumb.asImageBitmap(), a.title, Modifier.fillMaxWidth().height(340.dp))
                                else Spacer(Modifier.height(340.dp))
                            }
                        }
                    }
                } else if (app != null) {
                    key(app.id, log) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = {
                            sessions.view(app, log).also { v ->
                                (v.parent as? ViewGroup)?.removeView(v)
                                v.layoutParams = ViewGroup.LayoutParams(-1, -1)
                            }
                        })
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("PocketDock", Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary)
                            IconButton(onClick = { settings = true }) { Icon(painterResource(R.drawable.ic_settings), "Settings") }
                        }
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                            placeholder = { Text("Search apps") }, singleLine = true, shape = RoundedCornerShape(28.dp))
                        LazyVerticalGrid(GridCells.Adaptive((prefs.iconSize + 32).dp), contentPadding = PaddingValues(12.dp)) {
                            items(apps.filter { it.title.contains(query, true) }, key = { it.id }) { a ->
                                Column(
                                    Modifier.clip(RoundedCornerShape(16.dp))
                                        .combinedClickable(onClick = { launch(a) }, onLongClick = { deleting = a }).padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    AppIcon(a, prefs.iconSize)
                                    Text(a.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                                    Box(Modifier.padding(top = 3.dp).size(6.dp).clip(CircleShape).background(
                                        if (sessions.open.any { it.id == a.id }) MaterialTheme.colorScheme.primary else Color.Transparent))
                                }
                            }
                        }
                    }
                }
            }
            NavigationBar {
                Nav(R.drawable.ic_home, "Home", current == null && !recents && !settings) { leave(); recents = false; settings = false }
                Nav(R.drawable.ic_recent, "Recent ${sessions.open.size}", recents) { leave(); recents = true; settings = false }
                Nav(R.drawable.ic_shell, "Shell", current?.type == "shell") {
                    leave()
                    launch(MiniApp("_terminal", "Terminal", "", null, filesDir, "shell", org.json.JSONObject()))
                }
                if (current?.type == "server") Nav(R.drawable.ic_log, if (log) "Web" else "Log", log) { log = !log }
                Nav(R.drawable.ic_add, "Add", adding) { adding = true }
            }
        }

        if (adding) AddDialog(
            folders = linked.map { it to folders.name(it) },
            dismiss = { adding = false },
            zip = { adding = false; picker.launch(arrayOf("application/zip", "application/octet-stream")) },
            folder = { adding = false; folderPicker.launch(null) },
            github = { address ->
                adding = false
                background("Downloading from GitHub…", { GitHub.install(store, GitHub.parse(address)) }) { ids ->
                    closeIds(ids)
                    toast("Added ${ids.joinToString()}")
                }
            },
            rescan = { adding = false; rescan("Scanning folders…") },
            unlink = { folders.remove(it); linked = folders.list() }
        )

        busy?.let { label ->
            AlertDialog(
                onDismissRequest = {},
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        Text(label, Modifier.padding(start = 16.dp))
                    }
                },
                confirmButton = {}
            )
        }

        deleting?.let { a ->
            var allowed by remember(a) { mutableStateOf(sessions.granted(a.id)) }
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text(a.title) },
                text = {
                    Column {
                        if (a.type != "static") Text("Runs code that can use the network and read other apps' data.")
                        a.permissions.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p)
                                    Text(a.json.getJSONObject("permissions").optString(p), fontSize = 12.sp)
                                }
                                Switch(p in allowed, { on -> allowed = if (on) allowed + p else allowed - p })
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { sessions.close(a); sessions.consent(a, allowed); deleting = null; open(a) }) { Text("Save and open") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            sessions.close(a); folders.forget(a.id); store.delete(a); apps = store.list(); current = null; deleting = null
                        }) { Text("Delete app") }
                        GitHub.sourceOf(store, a)?.let { source ->
                            TextButton(onClick = {
                                sessions.close(a); current = null; deleting = null
                                background("Updating ${a.title}…", { GitHub.install(store, source, a.id) }) { toast("${a.title} updated") }
                            }) { Text("Update") }
                        }
                    }
                }
            )
        }
    }

    @Composable
    private fun RowScope.Nav(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) {
        NavigationBarItem(selected, onClick, icon = { Icon(painterResource(icon), label) }, label = { Text(label, maxLines = 1) })
    }

    @Composable
    private fun AppIcon(app: MiniApp, size: Int) {
        val bitmap = remember(app) { app.icon?.let { BitmapFactory.decodeFile(File(app.dir, it).path) } }
        val shape = RoundedCornerShape((size / 3).dp)
        if (bitmap != null) Image(bitmap.asImageBitmap(), app.title, Modifier.size(size.dp).clip(shape))
        else {
            val hue = ((app.id.hashCode() % 360 + 360) % 360).toFloat()
            val colors = listOf(Color.hsv(hue, 0.55f, 0.9f), Color.hsv((hue + 40) % 360, 0.75f, 0.65f))
            Box(Modifier.size(size.dp).clip(shape).background(Brush.linearGradient(colors)), contentAlignment = Alignment.Center) {
                Text(app.title.take(1).uppercase(), fontSize = (size / 2.4f).sp, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

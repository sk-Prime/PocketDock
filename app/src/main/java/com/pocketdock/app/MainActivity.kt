@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.pocketdock.app

import android.graphics.BitmapFactory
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = AppStore(this).apply { installSample() }
        val sessions = Sessions(this)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Dock(store, sessions) } } }
    }

    @Composable
    private fun Dock(store: AppStore, sessions: Sessions) {
        var apps by remember { mutableStateOf(store.list()) }
        var current by remember { mutableStateOf<MiniApp?>(null) }
        var recents by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf<MiniApp?>(null) }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching { contentResolver.openInputStream(uri)!!.use { store.install(it) } }
                .onSuccess {
                    sessions.open.toList().forEach { sessions.close(it) }
                    apps = store.list()
                }
                .onFailure { Toast.makeText(this, "Import failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
        fun launch(app: MiniApp) { sessions.show(app); current = app; recents = false }
        fun leave() { current?.let { sessions.snapshot(it) }; current = null }

        BackHandler(enabled = recents || current != null) {
            val web = current?.let { sessions.view(it) }
            if (recents) recents = false
            else if (web?.canGoBack() == true) web.goBack()
            else leave()
        }

        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val app = current
                if (recents) {
                    if (sessions.open.isEmpty()) Text("No open apps", Modifier.align(Alignment.Center))
                    LazyRow(
                        Modifier.align(Alignment.Center), contentPadding = PaddingValues(24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        items(sessions.open, key = { it.id }) { a ->
                            Card(onClick = { launch(a) }, modifier = Modifier.width(220.dp)) {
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
                    key(app.id) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = {
                            sessions.view(app).also { v ->
                                (v.parent as? ViewGroup)?.removeView(v)
                                v.layoutParams = ViewGroup.LayoutParams(-1, -1)
                            }
                        })
                    }
                } else {
                    LazyVerticalGrid(GridCells.Adaptive(88.dp), contentPadding = PaddingValues(12.dp)) {
                        items(apps, key = { it.id }) { a ->
                            Column(
                                Modifier.combinedClickable(onClick = { launch(a) }, onLongClick = { deleting = a }).padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AppIcon(a)
                                Text(a.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { leave(); recents = false }) { Text("Home") }
                TextButton(onClick = { leave(); recents = true }) { Text("Recents (${sessions.open.size})") }
                TextButton(onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Add") }
            }
        }

        deleting?.let { a ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Delete ${a.title}?") },
                confirmButton = {
                    TextButton(onClick = { sessions.close(a); store.delete(a); apps = store.list(); deleting = null }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
            )
        }
    }

    @Composable
    private fun AppIcon(app: MiniApp) {
        val bitmap = remember(app) { app.icon?.let { BitmapFactory.decodeFile(File(app.dir, it).path) } }
        if (bitmap != null) Image(bitmap.asImageBitmap(), app.title, Modifier.size(56.dp))
        else Surface(Modifier.size(56.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) { Text(app.title.take(1), fontSize = 24.sp) }
        }
    }
}

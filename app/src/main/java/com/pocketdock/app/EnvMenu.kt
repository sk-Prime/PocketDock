package com.pocketdock.app

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlin.concurrent.thread

/** Back up, restore or reset the PDN Linux environment. All sessions are closed first. */
@Composable
fun EnvMenu(activity: ComponentActivity, show: Boolean, distro: String, closeAll: () -> Unit, dismiss: () -> Unit) {
    var confirmReset by remember { mutableStateOf(false) }
    fun run(name: String, work: () -> Unit) {
        closeAll()
        dismiss()
        Toast.makeText(activity, "$name started. Keep the app open.", Toast.LENGTH_LONG).show()
        thread {
            val result = runCatching(work)
            activity.runOnUiThread {
                val text = result.exceptionOrNull()?.let { "$name failed: ${it.message}" } ?: "$name finished"
                Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri ->
        if (uri != null) run("Backup") { activity.contentResolver.openOutputStream(uri)!!.use { Linux.backup(activity, it) } }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run("Restore") { activity.contentResolver.openInputStream(uri)!!.use { Linux.restore(activity, it) } }
    }
    if (show) AlertDialog(
        onDismissRequest = { confirmReset = false; dismiss() },
        title = { Text("Linux environment") },
        text = {
            Column {
                TextButton(onClick = { save.launch("pocketdock-env.tar.gz") }) { Text("Back up") }
                TextButton(onClick = { load.launch(arrayOf("*/*")) }) { Text("Restore (replaces current)") }
                TextButton(onClick = {
                    if (confirmReset) { confirmReset = false; run("Reset") { Linux.reset(activity) } }
                    else confirmReset = true
                }) { Text(if (confirmReset) "Tap again to erase and reinstall $distro" else "Reset") }
            }
        },
        confirmButton = { TextButton(onClick = { confirmReset = false; dismiss() }) { Text("Close") } }
    )
}

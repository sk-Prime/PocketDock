package com.pocketdock.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Floating window to add apps. folders holds (uri, name) pairs. */
@Composable
fun AddDialog(
    folders: List<Pair<String, String>>, dismiss: () -> Unit, zip: () -> Unit, folder: () -> Unit,
    github: (String) -> Unit, rescan: () -> Unit, unlink: (String) -> Unit
) {
    var address by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Add apps") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Button(onClick = zip, Modifier.fillMaxWidth()) { Text("Zip file") }
                Button(onClick = folder, Modifier.fillMaxWidth()) { Text("Folder (one app or many)") }
                HorizontalDivider()
                OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(),
                    label = { Text("GitHub owner/repo or URL") }, singleLine = true)
                OutlinedButton(onClick = { github(address) }, Modifier.fillMaxWidth(), enabled = address.isNotBlank()) {
                    Text("Add from GitHub")
                }
                if (folders.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Linked folders", color = MaterialTheme.colorScheme.primary)
                    folders.forEach { (uri, name) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { unlink(uri) }) { Text("Unlink") }
                        }
                    }
                    TextButton(onClick = rescan) { Text("Rescan folders") }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Close") } }
    )
}

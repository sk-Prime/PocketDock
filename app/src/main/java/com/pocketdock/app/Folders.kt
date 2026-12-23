package com.pocketdock.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import org.json.JSONObject
import java.io.File

/**
 * Folders picked by the user. Each app inside is copied to private storage, and
 * only changed files are copied again, so installed dependencies survive edits.
 */
class Folders(private val context: Context, private val store: AppStore) {
    private val prefs = context.getSharedPreferences("folders", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    /** changed: ids whose files changed. errors: one line per app that failed. */
    class Result(val changed: List<String>, val errors: List<String>)

    private class Entry(val doc: String, val name: String, val dir: Boolean, val stamp: String)

    fun list(): List<String> = prefs.getStringSet("uris", null).orEmpty().sorted()
    private fun hidden(): Set<String> = prefs.getStringSet("hidden", null).orEmpty()

    fun name(uri: String): String = DocumentsContract.getTreeDocumentId(Uri.parse(uri)).substringAfter(':').ifEmpty { "Storage" }

    fun add(uri: Uri) {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Picking a folder again brings back apps that were deleted from it
        val back = hidden().filterNot { it.startsWith("$uri|") }.toSet()
        prefs.edit().putStringSet("uris", list().toSet() + uri.toString()).putStringSet("hidden", back).apply()
    }

    /** Apps already imported stay, but no longer follow the folder. */
    fun remove(uri: String) {
        prefs.edit().putStringSet("uris", list().toSet() - uri).apply()
        store.list().filter { store.source(it.id)?.optString("uri") == uri }.forEach { store.setSource(it.id, null) }
        runCatching { resolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Call before deleting a linked app, so a rescan does not add it again. */
    fun forget(id: String) {
        val s = store.source(id) ?: return
        if (s.optString("type") != "folder") return
        prefs.edit().putStringSet("hidden", hidden() + "${s.getString("uri")}|${s.getString("doc")}").apply()
    }

    fun linked(id: String) = store.source(id)?.optString("type") == "folder"

    private fun children(tree: Uri, doc: String): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        val cursor = resolver.query(uri, columns, null, null, null) ?: error("Folder is not available")
        return cursor.use { c ->
            val out = mutableListOf<Entry>()
            while (c.moveToNext()) {
                val modified = c.getLong(4)
                // Without a modification time there is no way to tell, so always copy
                val stamp = if (modified == 0L) "new-${System.nanoTime()}" else "${c.getLong(3)}:$modified"
                out.add(Entry(c.getString(0), c.getString(1), c.getString(2) == Document.MIME_TYPE_DIR, stamp))
            }
            out
        }
    }

    /** Folders holding an app.json: the picked folder itself, or up to two levels below. */
    private fun find(tree: Uri, doc: String, depth: Int): List<String> {
        val items = children(tree, doc)
        if (items.any { !it.dir && it.name == "app.json" }) return listOf(doc)
        if (depth == 0) return emptyList()
        return items.filter { it.dir && !it.name.startsWith(".") && it.name != "node_modules" }
            .flatMap { find(tree, it.doc, depth - 1) }
    }

    private fun files(tree: Uri, doc: String, prefix: String, modules: Boolean, out: MutableMap<String, Entry>) {
        for (e in children(tree, doc)) {
            if (e.name == ".git" || e.name == "__pycache__" || (!modules && e.name == "node_modules")) continue
            if (e.dir) files(tree, e.doc, "$prefix${e.name}/", modules, out)
            else out[prefix + e.name] = e
        }
    }

    private fun open(tree: Uri, e: Entry) =
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.doc)) ?: error("Cannot read ${e.name}")

    /** Copies what changed from one app folder. Returns the id and whether anything changed. */
    @Synchronized private fun copy(uri: String, doc: String, expected: String?): Pair<String, Boolean> {
        val tree = Uri.parse(uri)
        val manifest = children(tree, doc).firstOrNull { !it.dir && it.name == "app.json" } ?: error("app.json is missing")
        val json = JSONObject(open(tree, manifest).use { it.readBytes().decodeToString() })
        val source = mutableMapOf<String, Entry>()
        files(tree, doc, "", json.optString("type") == "static", source)
        // Validate before touching the working copy, so a half-edited app.json does no harm
        val app = store.parse(json, store.appDir("x")) { it.removePrefix("./") in source }
        require(expected == null || app.id == expected) { "The id in app.json changed. Rescan folders." }

        val previous = store.source(app.id)?.takeIf { it.optString("doc") == doc && it.optString("uri") == uri }
        val old = previous?.optJSONObject("files") ?: JSONObject()
        val code = File(store.appDir(app.id), "code")
        // First link over a zip or GitHub copy: start clean
        if (previous == null) { Linux.rm(code); File(store.appDir(app.id), "installed").delete() }
        code.mkdirs()

        var changed = previous == null
        var dependencies = false
        for ((path, e) in source) {
            val target = store.inside(code, path)
            if (old.optString(path) == e.stamp && target.isFile) continue
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            open(tree, e).use { i -> part.outputStream().use { i.copyTo(it) } }
            require(part.renameTo(target)) { "Could not save $path" }
            changed = true
            if (path in listOf("app.json", "requirements.txt", "package.json")) dependencies = true
        }
        for (path in old.keys()) if (path !in source) { store.inside(code, path).delete(); changed = true }

        if (dependencies) File(store.appDir(app.id), "installed").delete()
        store.setSource(app.id, JSONObject().put("type", "folder").put("uri", uri).put("doc", doc)
            .put("files", JSONObject(source.mapValues { it.value.stamp })))
        return app.id to changed
    }

    /** Refreshes one linked app. Returns true if its files changed. */
    fun sync(id: String): Boolean {
        val s = store.source(id) ?: return false
        return copy(s.getString("uri"), s.getString("doc"), id).second
    }

    fun rescan(): Result {
        val changed = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (uri in list()) {
            val docs = try {
                val tree = Uri.parse(uri)
                find(tree, DocumentsContract.getTreeDocumentId(tree), 2)
            } catch (e: Exception) { errors.add("${name(uri)}: ${e.message}"); continue }
            if (docs.isEmpty()) errors.add("${name(uri)}: no app.json found")
            for (doc in docs) {
                if ("$uri|$doc" in hidden()) continue
                val label = doc.substringAfterLast('/')
                try {
                    val tree = Uri.parse(uri)
                    val manifest = children(tree, doc).first { !it.dir && it.name == "app.json" }
                    val id = JSONObject(open(tree, manifest).use { it.readBytes().decodeToString() }).getString("id")
                    require(seen.add(id)) { "Another folder already uses the id $id" }
                    if (copy(uri, doc, id).second) changed.add(id)
                } catch (e: Exception) { errors.add("$label: ${e.message}") }
            }
        }
        return Result(changed, errors)
    }
}

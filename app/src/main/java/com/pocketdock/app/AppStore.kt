package com.pocketdock.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

data class MiniApp(val id: String, val title: String, val entry: String, val icon: String?, val dir: File, val type: String, val json: JSONObject) {
    val permissions: Set<String> get() = json.optJSONObject("permissions")?.keys()?.asSequence()?.toSet().orEmpty()
}

class AppStore(private val context: Context) {
    private val root = File(context.filesDir, "apps").apply { mkdirs() }

    fun list(): List<MiniApp> = root.listFiles().orEmpty()
        .mapNotNull { runCatching { read(File(it, "code")) }.getOrNull() }
        .sortedBy { it.title.lowercase() }

    private fun read(dir: File): MiniApp {
        val j = JSONObject(File(dir, "app.json").readText())
        val id = j.getString("id")
        require(id.length <= 50 && Regex("[a-z0-9]+([.-][a-z0-9]+)*").matches(id)) { "Invalid id" }
        val type = j.getString("type")
        require(type in listOf("static", "server", "cli")) { "Unknown type" }
        val entry = j.optString("entry")
        if (type == "static") require(entry.isNotEmpty() && inside(dir, entry).isFile) { "Entry file not found" }
        else require(j.optString("start").isNotBlank()) { "Missing start command" }
        return MiniApp(id, j.getString("title"), entry, j.optString("icon").ifEmpty { null }, dir, type, j)
    }

    private fun inside(dir: File, name: String): File {
        val f = File(dir, name)
        require(f.canonicalPath.startsWith(dir.canonicalPath + File.separator)) { "Unsafe path: $name" }
        return f
    }

    /** Returns the id of the installed app. */
    fun install(input: InputStream): String {
        val temp = File(context.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        try {
            var total = 0L
            ZipInputStream(input).use { zip ->
                val buffer = ByteArray(8192)
                while (true) {
                    val e = zip.nextEntry ?: break
                    // Some zip tools add a "./" entry for the root itself
                    if (e.isDirectory && File(temp, e.name).canonicalPath == temp.canonicalPath) continue
                    val out = inside(temp, e.name)
                    if (e.isDirectory) { out.mkdirs(); continue }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { o ->
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= 100_000_000) { "App is larger than 100 MB" }
                            o.write(buffer, 0, n)
                        }
                    }
                }
            }
            val app = read(temp)
            val target = File(root, "${app.id}/code")
            target.parentFile?.mkdirs()
            // Keep the old version until the new one is in place
            val old = File(root, "${app.id}/code.old")
            Linux.rm(old)
            if (target.exists()) require(target.renameTo(old)) { "Could not replace app" }
            if (!temp.renameTo(target)) {
                old.renameTo(target)
                error("Could not save app")
            }
            Linux.rm(old)
            File(root, "${app.id}/installed").delete()
            return app.id
        } finally {
            temp.deleteRecursively()
        }
    }

    fun delete(app: MiniApp) { Linux.rm(File(root, app.id)) }

    fun installSample() {
        val prefs = context.getSharedPreferences("main", Context.MODE_PRIVATE)
        if (prefs.getBoolean("sample", false)) return
        val dir = File(root, "sample.counter/code").apply { mkdirs() }
        for (name in listOf("app.json", "index.html")) {
            context.assets.open("sample/$name").use { i -> File(dir, name).outputStream().use { i.copyTo(it) } }
        }
        prefs.edit().putBoolean("sample", true).apply()
    }
}

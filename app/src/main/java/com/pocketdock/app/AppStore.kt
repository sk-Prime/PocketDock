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

    private fun read(dir: File): MiniApp =
        parse(JSONObject(File(dir, "app.json").readText()), dir) { inside(dir, it).isFile }

    /** Checks app.json. hasFile answers whether the app contains a path. */
    fun parse(j: JSONObject, dir: File, hasFile: (String) -> Boolean): MiniApp {
        val id = j.getString("id")
        require(id.length <= 50 && Regex("[a-z0-9]+([.-][a-z0-9]+)*").matches(id)) { "Invalid id" }
        val type = j.getString("type")
        require(type in listOf("static", "server", "cli")) { "Unknown type" }
        val entry = j.optString("entry")
        if (type == "static") require(entry.isNotEmpty() && hasFile(entry)) { "Entry file not found" }
        else require(j.optString("start").isNotBlank()) { "Missing start command" }
        return MiniApp(id, j.getString("title"), entry, j.optString("icon").ifEmpty { null }, dir, type, j)
    }

    fun inside(dir: File, name: String): File {
        val f = File(dir, name)
        require(f.canonicalPath.startsWith(dir.canonicalPath + File.separator)) { "Unsafe path: $name" }
        return f
    }

    fun appDir(id: String) = File(root, id)

    /** Where an app came from (folder or GitHub), or null for a zip. */
    fun source(id: String): JSONObject? =
        runCatching { JSONObject(File(appDir(id), "source.json").readText()) }.getOrNull()

    fun setSource(id: String, source: JSONObject?) {
        val f = File(appDir(id), "source.json")
        if (source == null) f.delete() else { f.parentFile?.mkdirs(); f.writeText(source.toString()) }
    }

    /** Runs block with an empty scratch folder. */
    fun <T> withTemp(block: (File) -> T): T {
        val temp = File(context.cacheDir, "import-${System.nanoTime()}").apply { mkdirs() }
        try { return block(temp) } finally { Linux.rm(temp) }
    }

    fun unzip(input: InputStream, into: File) {
        var total = 0L
        ZipInputStream(input).use { zip ->
            val buffer = ByteArray(8192)
            while (true) {
                val e = zip.nextEntry ?: break
                // Some zip tools add a "./" entry for the root itself
                if (e.isDirectory && File(into, e.name).canonicalPath == into.canonicalPath) continue
                val out = inside(into, e.name)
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
    }

    /** Returns the id of the installed app. */
    fun install(input: InputStream): String = withTemp { unzip(input, it); replace(it, null) }

    /** Moves an unpacked app into place. The folder `from` is consumed. */
    @Synchronized fun replace(from: File, source: JSONObject?): String {
        val app = read(from)
        val target = File(root, "${app.id}/code")
        target.parentFile?.mkdirs()
        // Keep the old version until the new one is in place
        val old = File(root, "${app.id}/code.old")
        Linux.rm(old)
        if (target.exists()) require(target.renameTo(old)) { "Could not replace app" }
        if (!from.renameTo(target)) {
            old.renameTo(target)
            error("Could not save app")
        }
        Linux.rm(old)
        File(root, "${app.id}/installed").delete()
        setSource(app.id, source)
        return app.id
    }

    fun delete(app: MiniApp) { Linux.rm(File(root, app.id)) }

    fun installDefaultApp() {
        val prefs = context.getSharedPreferences("main", Context.MODE_PRIVATE)
        if (prefs.getBoolean("sample_tally", false)) return
        val dir = File(root, "com.example.tally/code").apply { mkdirs() }
        for (name in listOf("app.json", "index.html", "script.js", "style.css", "icon.png")) {
            context.assets.open("tally/$name").use { i -> File(dir, name).outputStream().use { i.copyTo(it) } }
        }
        // First run after upgrade: drop the old bundled Counter
        Linux.rm(File(root, "sample.counter"))
        prefs.edit().putBoolean("sample_tally", true).apply()
    }
}

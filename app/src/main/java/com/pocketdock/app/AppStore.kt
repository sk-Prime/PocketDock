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

    fun install(input: InputStream): MiniApp {
        val temp = File(context.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        try {
            var total = 0L
            ZipInputStream(input).use { zip ->
                val buffer = ByteArray(8192)
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.trimStart('/').trimEnd('/')
                    if (name.isEmpty() || name == ".") continue
                    val out = inside(temp, name)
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
            target.deleteRecursively()
            File(root, "${app.id}/installed").delete()
            target.parentFile?.mkdirs()
            moveDir(temp, target)
            return app
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun moveDir(src: File, dst: File) {
        if (src.renameTo(dst)) return
        if (dst.exists()) dst.deleteRecursively()
        dst.mkdirs()
        src.walkTopDown().forEach { f ->
            val rel = f.relativeTo(src).path
            if (rel.isEmpty()) return@forEach
            val out = File(dst, rel)
            if (f.isDirectory) out.mkdirs() else {
                out.parentFile?.mkdirs()
                f.copyTo(out, overwrite = true)
            }
        }
        require(File(dst, "app.json").isFile) { "Could not save app" }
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

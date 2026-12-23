package com.pocketdock.app

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Installs and updates apps from public GitHub repositories. */
object GitHub {
    /**
     * Accepts owner/repo, a github.com address, or .../tree/<branch>/<folder>.
     * A branch name containing "/" is not supported in the address.
     */
    fun parse(text: String): JSONObject {
        val parts = text.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .removePrefix("github.com/").substringBefore('?').substringBefore('#').trim('/').split('/')
        require(parts.size >= 2) { "Enter owner/repo or a GitHub address" }
        val repo = "${parts[0]}/${parts[1].removeSuffix(".git")}"
        require(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(repo)) { "Not a GitHub repository" }
        val tree = parts.size >= 4 && parts[2] == "tree"
        require(parts.size == 2 || tree) { "Use a repository or folder address" }
        return JSONObject().put("type", "github").put("repo", repo)
            .put("ref", if (tree) parts[3] else "HEAD")
            .put("path", if (tree) parts.drop(4).joinToString("/") else "")
    }

    /** The GitHub source of an app: how it was installed, or the "github" field in app.json. */
    fun sourceOf(store: AppStore, app: MiniApp): JSONObject? {
        val saved = store.source(app.id)
        if (saved != null) return saved.takeIf { it.optString("type") == "github" }
        val field = app.json.optString("github")
        return if (field.isEmpty()) null else runCatching { parse(field) }.getOrNull()
    }

    private fun download(source: JSONObject, to: File) {
        val url = URL("https://codeload.github.com/${source.getString("repo")}/zip/${source.getString("ref")}")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            require(c.responseCode == 200) {
                if (c.responseCode == 404) "Repository or branch not found (private ones are not supported)"
                else "GitHub answered ${c.responseCode}"
            }
            c.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 100_000_000) { "Download is larger than 100 MB" }
                        out.write(buffer, 0, n)
                    }
                }
            }
        } finally { c.disconnect() }
    }

    private fun find(dir: File, depth: Int): List<File> {
        if (File(dir, "app.json").isFile) return listOf(dir)
        if (depth == 0) return emptyList()
        return dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedBy { it.name }.flatMap { find(it, depth - 1) }
    }

    /** Installs every app at the source, or only the one with id `only`. Returns installed ids. */
    fun install(store: AppStore, source: JSONObject, only: String? = null): List<String> = store.withTemp { temp ->
        val zip = File(temp, "repo.zip")
        download(source, zip)
        val out = File(temp, "files").apply { mkdirs() }
        zip.inputStream().use { store.unzip(it, out) }
        // GitHub wraps everything in one "repo-ref" folder
        val top = out.listFiles().orEmpty().singleOrNull { it.isDirectory } ?: error("Unexpected download")
        val path = source.getString("path")
        val base = if (path.isEmpty()) top else store.inside(top, path)
        val found = find(base, 2).map { dir ->
            val id = runCatching { JSONObject(File(dir, "app.json").readText()).getString("id") }.getOrNull()
            dir to id
        }.filter { only == null || it.second == only }
        require(found.isNotEmpty()) { if (only == null) "No app.json found" else "$only is not in the repository" }
        require(found.map { it.second }.toSet().size == found.size) { "Two apps have the same id" }
        // Paths are recorded before the folders are moved away
        val plan = found.map { (dir, _) ->
            dir to JSONObject(source.toString()).put("path", dir.relativeTo(top).invariantSeparatorsPath)
        }
        plan.map { (dir, saved) -> store.replace(dir, saved) }
    }
}

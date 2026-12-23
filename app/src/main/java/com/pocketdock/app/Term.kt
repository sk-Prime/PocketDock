package com.pocketdock.app

import android.app.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import android.content.Intent
import android.graphics.Color
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

object Pty {
    init { System.loadLibrary("pty") }
    @JvmStatic external fun start(args: Array<String>, env: Array<String>): IntArray
    @JvmStatic external fun resize(fd: Int, cols: Int, rows: Int)
    @JvmStatic external fun stop(pid: Int)
}

object Linux {
    // rm does not follow symlinks; Alpine and venvs contain many
    fun rm(f: File) { ProcessBuilder("/system/bin/rm", "-rf", f.path).start().waitFor() }

    private fun tar(vararg args: String) {
        val p = ProcessBuilder("/system/bin/tar", *args).redirectErrorStream(true).start()
        val message = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { message.take(200) }
    }

    private fun unpack(c: Context, input: InputStream) {
        val tmp = File(c.filesDir, "rootfs.tmp").also { rm(it); it.mkdirs() }
        val file = File(c.cacheDir, "env.tar.gz")
        file.outputStream().use { input.copyTo(it) }
        tar("-xzf", file.path, "-C", tmp.path)
        file.delete()
        check(File(tmp, "bin/busybox").isFile) { "Not an Alpine environment" }
        dns(tmp)
        val dir = File(c.filesDir, "rootfs")
        rm(dir)
        check(tmp.renameTo(dir)) { "Could not save Alpine" }
    }

    private fun dns(root: File) {
        val conf = File(root, "etc/resolv.conf")
        if (conf.length() == 0L) runCatching { conf.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n") }
    }

    @Synchronized private fun rootfs(c: Context): File {
        val dir = File(c.filesDir, "rootfs")
        if (!dir.isDirectory) c.assets.open("alpine.bin").use { unpack(c, it) }
        dns(dir)
        return dir
    }

    // Dependencies are installed again on the next start
    private fun forget(c: Context) = File(c.filesDir, "apps").listFiles().orEmpty().forEach {
        rm(File(it, "env")); rm(File(it, "installed"))
    }

    @Synchronized fun backup(c: Context, out: OutputStream) {
        val file = File(c.cacheDir, "backup.tar.gz")
        tar("-czf", file.path, "-C", rootfs(c).path, ".")
        file.inputStream().use { it.copyTo(out) }
        file.delete()
    }

    @Synchronized fun restore(c: Context, input: InputStream) { unpack(c, input); forget(c) }

    @Synchronized fun reset(c: Context) { rm(File(c.filesDir, "rootfs")); forget(c) }

    fun start(c: Context, script: String?, env: Map<String, String>): IntArray {
        val native = c.applicationInfo.nativeLibraryDir
        val lib = File(c.filesDir, "lib").apply { mkdirs() }
        for ((asset, name) in listOf("talloc.bin" to "libtalloc.so.2", "shmem.bin" to "libandroid-shmem.so")) {
            c.assets.open(asset).use { i -> File(lib, name).outputStream().use { i.copyTo(it) } }
        }
        val args = mutableListOf(
            "$native/libproot.so", "--kill-on-exit", "--link2symlink", "-0",
            "-r", rootfs(c).path, "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", File(c.filesDir, "apps").path + ":/apps", "-w", "/root", "/bin/sh"
        )
        args += if (script == null) listOf("-l") else listOf("-c", script)
        val vars = mapOf(
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "HOME" to "/root", "TERM" to "xterm-256color", "PROOT_TMP_DIR" to c.cacheDir.path,
            "PROOT_LOADER" to "$native/libproot-loader.so", "LD_LIBRARY_PATH" to lib.path
        ) + env
        return Pty.start(args.toTypedArray(), vars.map { "${it.key}=${it.value}" }.toTypedArray())
    }
}

/** Terminal colors and size, pushed to every open terminal page. */
object TermStyle {
    var json = "{}"
        private set
    val views = mutableSetOf<WebView>()
    var toggleKeys: () -> Unit = {}
    fun update(value: String) { json = value; views.forEach { paint(it); apply(it) } }
    // A WebView is white until its page draws, so color it first
    fun color() = Color.parseColor(org.json.JSONObject(json).optString("bg", "#000000"))
    fun paint(v: WebView) = v.setBackgroundColor(color())
    fun apply(v: WebView) = v.evaluateJavascript("window.cfg&&cfg($json)", null)
}

/** One process plus its terminal view. All state is touched on the main thread. */
class Term(activity: Activity, script: String?, env: Map<String, String>, val port: Int, private val file: File? = null) {
    val view = WebView(activity)
    @Volatile var alive = true
        private set
    private var pid = 0
    private var fd: ParcelFileDescriptor? = null
    private var ready = false
    private var closed = false
    private var cols = 0
    private var rows = 0
    private var log = ByteArrayOutputStream()

    init {
        view.settings.javaScriptEnabled = true
        // Bridge is only on this bundled page, never on app pages
        view.addJavascriptInterface(this, "A")
        TermStyle.paint(view)
        TermStyle.views.add(view)
        view.loadUrl("file:///android_asset/term/term.html")
        thread {
            try {
                val r = Linux.start(activity, script, env)
                check(r[0] > 0) { "Could not start a terminal process" }
                val f = ParcelFileDescriptor.adoptFd(r[1])
                val input = ParcelFileDescriptor.AutoCloseInputStream(f.dup())
                view.post {
                    if (closed) { Pty.stop(r[0]); f.close() }
                    else { pid = r[0]; fd = f; applySize() }
                }
                val buf = ByteArray(4096)
                runCatching {
                    input.use {
                      while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        val chunk = buf.copyOf(n)
                        view.post { output(chunk) }
                      }
                    }
                }
                view.post { alive = false; output("\r\n[process exited]\r\n".toByteArray()) }
            } catch (e: Exception) {
                view.post { alive = false; output("${e.message}\r\n".toByteArray()) }
            }
        }
    }

    private fun output(b: ByteArray) {
        if (closed) return
        if (log.size() > 200_000) log = ByteArrayOutputStream()
        log.write(b)
        file?.let { if (it.length() < 1_000_000) runCatching { it.appendBytes(b) } }
        if (ready) write(b)
    }

    private fun write(b: ByteArray) =
        view.evaluateJavascript("w('${Base64.encodeToString(b, Base64.NO_WRAP)}')", null)

    private fun applySize() { val f = fd ?: return; if (cols > 0 && rows > 0) Pty.resize(f.fd, cols, rows) }

    @JavascriptInterface fun style() = TermStyle.json

    @JavascriptInterface fun ready() { view.post { ready = true; TermStyle.apply(view); write(log.toByteArray()) } }
    @JavascriptInterface fun size(cols: Int, rows: Int) { view.post { this.cols = cols; this.rows = rows; applySize() } }
    private val clipboard get() = view.context.getSystemService(ClipboardManager::class.java)
    @JavascriptInterface fun copy(s: String) {
        view.post {
            clipboard.setPrimaryClip(ClipData.newPlainText("Shell", s))
            Toast.makeText(view.context, "Copied", Toast.LENGTH_SHORT).show()
        }
    }
    @JavascriptInterface fun paste() {
        view.post {
            val s = clipboard.primaryClip?.getItemAt(0)?.coerceToText(view.context)?.toString() ?: return@post
            view.evaluateJavascript("paste('${Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP)}')", null)
        }
    }
    @JavascriptInterface fun toggleKeys() { view.post { TermStyle.toggleKeys() } }

    @JavascriptInterface fun send(s: String) {
        view.post {
            val f = fd ?: return@post
            if (alive) runCatching { java.io.FileOutputStream(f.fileDescriptor).write(s.toByteArray()) }
        }
    }

    fun close() {
        closed = true
        alive = false
        if (pid > 0) Pty.stop(pid)
        pid = 0
        fd?.close()
        fd = null
        TermStyle.views.remove(view)
        view.destroy()
    }
}

class KeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    companion object { var stopAll: (() -> Unit)? = null }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            stopAll?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        val stop = PendingIntent.getService(this, 0, Intent(this, KeepAlive::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("run", "Running apps", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "run").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PocketDock apps are running")
            .addAction(Notification.Action.Builder(null, "Stop all", stop).build()).build())
        return START_NOT_STICKY
    }
}

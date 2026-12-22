package com.pocketdock.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.Uri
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
        val dir = File(c.filesDir, "rootfs")
        rm(dir)
        check(tmp.renameTo(dir)) { "Could not save Alpine" }
    }

    @Synchronized private fun rootfs(c: Context): File {
        val dir = File(c.filesDir, "rootfs")
        if (dir.isDirectory) return dir
        c.assets.open("alpine.bin").use { unpack(c, it) }
        File(dir, "etc/resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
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
        val args = mutableListOf(
            c.applicationInfo.nativeLibraryDir + "/libproot.so", "--kill-on-exit", "-0",
            "-r", rootfs(c).path, "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", File(c.filesDir, "apps").path + ":/apps", "-w", "/root", "/bin/sh"
        )
        args += if (script == null) listOf("-l") else listOf("-c", script)
        val vars = mapOf(
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "HOME" to "/root", "TERM" to "xterm-256color", "PROOT_TMP_DIR" to c.cacheDir.path
        ) + env
        return Pty.start(args.toTypedArray(), vars.map { "${it.key}=${it.value}" }.toTypedArray())
    }
}

/** One process plus its terminal view. All state is touched on the main thread. */
class Term(activity: Activity, script: String?, env: Map<String, String>, val port: Int, private val file: File? = null, style: TermStyle = TermStyle("#000000", "#ECECF1", "#2a2a2a", "#444444", "#ECECF1", true)) {
    val view = WebView(activity)
    var alive = true
        private set
    private var pid = 0
    private var fd: ParcelFileDescriptor? = null
    private var ready = false
    private var closed = false
    private var log = ByteArrayOutputStream()

    init {
        view.settings.javaScriptEnabled = true
        view.setBackgroundColor(android.graphics.Color.parseColor(style.bg))
        view.visibility = android.view.View.INVISIBLE
        // Bridge is only on this bundled page, never on app pages
        view.addJavascriptInterface(this, "A")
        val q = "bg=${Uri.encode(style.bg)}&fg=${Uri.encode(style.fg)}&btn=${Uri.encode(style.btn)}&border=${Uri.encode(style.border)}&cursor=${Uri.encode(style.cursor)}&keys=${if (style.showKeys) 1 else 0}"
        view.loadUrl("file:///android_asset/term/term.html?$q")
        view.postDelayed({ if (!closed) view.visibility = android.view.View.VISIBLE }, 1500)
        thread {
            try {
                val r = Linux.start(activity, script, env)
                val f = ParcelFileDescriptor.adoptFd(r[1])
                view.post { if (closed) Pty.stop(r[0]) else { pid = r[0]; fd = f } }
                val input = ParcelFileDescriptor.AutoCloseInputStream(f.dup())
                val buf = ByteArray(4096)
                runCatching {
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        val chunk = buf.copyOf(n)
                        view.post { output(chunk) }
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

    @JavascriptInterface fun ready() { view.post { ready = true; write(log.toByteArray()); view.visibility = android.view.View.VISIBLE } }
    @JavascriptInterface fun size(cols: Int, rows: Int) { view.post { fd?.let { Pty.resize(it.fd, cols, rows) } } }
    @JavascriptInterface fun send(s: String) {
        view.post {
            val f = fd ?: return@post
            if (alive) runCatching { java.io.FileOutputStream(f.fileDescriptor).write(s.toByteArray()) }
        }
    }

    fun close() {
        closed = true
        if (pid > 0) Pty.stop(pid)
        pid = 0
        fd?.close()
        fd = null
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
        startForeground(1, Notification.Builder(this, "run").setSmallIcon(R.drawable.icon)
            .setContentTitle("PocketDock apps are running")
            .addAction(Notification.Action.Builder(null, "Stop all", stop).build()).build())
        return START_NOT_STICKY
    }
}

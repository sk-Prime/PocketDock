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
import kotlin.concurrent.thread

object Pty {
    init { System.loadLibrary("pty") }
    @JvmStatic external fun start(args: Array<String>, env: Array<String>): IntArray
    @JvmStatic external fun resize(fd: Int, cols: Int, rows: Int)
    @JvmStatic external fun stop(pid: Int)
}

object Linux {
    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    fun start(c: Context, script: String?, env: Map<String, String>, distro: String = "alpine"): IntArray {
        val pdn = c.applicationInfo.nativeLibraryDir + "/libpdn.so"
        val loader = c.applicationInfo.nativeLibraryDir + "/libproot-loader.so"
        val rootfsDir = File(c.filesDir, "pdn/rootfs")
        val tmp = File(c.cacheDir, "pdn-tmp")
        val apps = File(c.filesDir, "apps").apply { mkdirs() }
        rootfsDir.mkdirs(); tmp.mkdirs()
        File(c.filesDir, "rootfs").takeIf { it.exists() }?.let { runCatching { rm(it) } }
        val inst = "pocket"
        val bind = "--bind ${q(apps.path + ":/apps")}"
        val hostEnv = arrayOf(
            "PDN_ROOTFS_DIR=${rootfsDir.path}",
            "PROOT_TMP_DIR=${tmp.path}",
            "PROOT_LOADER=${loader.path}",
            "TMPDIR=${tmp.path}",
            "HOME=${c.filesDir.path}",
            "TERM=xterm-256color",
        )
        val installed = File(rootfsDir, inst).isDirectory
        val install = "${q(pdn)} install ${q(distro)} --name $inst --mirror auto"
        val guestEnv = buildString {
            env.forEach { (k, v) -> append(" --env ${q("$k=$v")}") }
            append(" --env ${q("TERM=xterm-256color")}")
        }
        val run = if (script == null)
            "exec ${q(pdn)} login $inst $bind$guestEnv"
        else
            "exec ${q(pdn)} exec $inst $bind$guestEnv -- /bin/sh -lc ${q(script)}"
        val cmd = if (installed) run else "$install && $run"
        return Pty.start(arrayOf("/system/bin/sh", "-c", cmd), hostEnv)
    }

    fun rm(f: File) { ProcessBuilder("/system/bin/rm", "-rf", f.path).start().waitFor() }

    @Synchronized fun reset(c: Context) {
        rm(File(c.filesDir, "pdn"))
        rm(File(c.filesDir, "rootfs"))
        forget(c)
    }

    @Synchronized fun backup(c: Context, out: java.io.OutputStream) {
        val pdn = c.applicationInfo.nativeLibraryDir + "/libpdn.so"
        val rootfsDir = File(c.filesDir, "pdn/rootfs")
        val tmp = File(c.cacheDir, "pdn-tmp").apply { mkdirs() }
        val outFile = File(c.cacheDir, "pocketdock-env.tar.gz")
        outFile.delete()
        val p = ProcessBuilder(pdn, "backup", "pocket", outFile.path)
        p.environment()["PDN_ROOTFS_DIR"] = rootfsDir.path
        p.environment()["PROOT_TMP_DIR"] = tmp.path
        p.environment()["PROOT_LOADER"] = c.applicationInfo.nativeLibraryDir + "/libproot-loader.so"
        p.environment()["TMPDIR"] = tmp.path
        p.redirectErrorStream(true)
        val proc = p.start()
        val msg = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { msg.take(200).ifBlank { "backup failed" } }
        outFile.inputStream().use { it.copyTo(out) }
        outFile.delete()
    }

    @Synchronized fun restore(c: Context, input: java.io.InputStream) {
        val pdn = c.applicationInfo.nativeLibraryDir + "/libpdn.so"
        val rootfsDir = File(c.filesDir, "pdn/rootfs").apply { mkdirs() }
        val tmp = File(c.cacheDir, "pdn-tmp").apply { mkdirs() }
        val inFile = File(c.cacheDir, "pocketdock-env.tar.gz")
        inFile.outputStream().use { input.copyTo(it) }
        rm(File(rootfsDir, "pocket"))
        val p = ProcessBuilder(pdn, "restore", "pocket", inFile.path)
        p.environment()["PDN_ROOTFS_DIR"] = rootfsDir.path
        p.environment()["PROOT_TMP_DIR"] = tmp.path
        p.environment()["PROOT_LOADER"] = c.applicationInfo.nativeLibraryDir + "/libproot-loader.so"
        p.environment()["TMPDIR"] = tmp.path
        p.redirectErrorStream(true)
        val proc = p.start()
        val msg = proc.inputStream.bufferedReader().readText()
        inFile.delete()
        check(proc.waitFor() == 0) { msg.take(200).ifBlank { "restore failed" } }
        forget(c)
    }

    fun forget(c: Context) = File(c.filesDir, "apps").listFiles().orEmpty().forEach {
        rm(File(it, "env")); rm(File(it, "installed"))
    }
}

/** One process plus its terminal view. All state is touched on the main thread. */
class Term(activity: Activity, script: String?, env: Map<String, String>, val port: Int, private val file: File? = null, style: TermStyle = TermStyle("#000000", "#ECECF1", "#2a2a2a", "#444444", "#ECECF1", true), distro: String = "alpine") {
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
                val r = Linux.start(activity, script, env, distro)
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

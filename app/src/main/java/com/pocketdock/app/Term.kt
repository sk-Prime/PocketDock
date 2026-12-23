package com.pocketdock.app

import android.app.*
import android.content.ClipData
import android.content.ClipboardManager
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

    private fun pdnBin(c: Context): String = c.applicationInfo.nativeLibraryDir + "/libpdn.so"
    private fun loaderBin(c: Context): String = c.applicationInfo.nativeLibraryDir + "/libproot-loader.so"

    // Execute via linker64 first to avoid execve() permission denial on extracted .so.
    private fun pdnCmd(c: Context): String {
        val pdn = q(pdnBin(c))
        return "pdn_run() { " +
            "if [ -x /system/bin/linker64 ]; then /system/bin/linker64 $pdn \"\$@\"; " +
            "elif [ -x $pdn ]; then $pdn \"\$@\"; " +
            "else echo \"[pocketdock] pdn not found/executable: $pdn\" >&2; ls -l $pdn >&2 2>&1; return 126; fi; }"
    }

    private fun hostEnv(c: Context, rootfsDir: File, tmp: File): Array<String> = arrayOf(
        "PDN_ROOTFS_DIR=${rootfsDir.path}",
        "PROOT_TMP_DIR=${tmp.path}",
        "PROOT_LOADER=${loaderBin(c)}",
        "PROOT_NO_SECCOMP=1",
        "TMPDIR=${tmp.path}",
        "HOME=${c.filesDir.path}",
        "PATH=/system/bin:/system/xbin",
        "TERM=xterm-256color",
        "LANG=en_US.UTF-8",
    )

    fun start(c: Context, script: String?, env: Map<String, String>, distro: String = "alpine"): IntArray {
        val rootfsDir = File(c.filesDir, "pdn/rootfs")
        val tmp = File(c.cacheDir, "pdn-tmp")
        val apps = File(c.filesDir, "apps").apply { mkdirs() }
        rootfsDir.mkdirs(); tmp.mkdirs()
        File(c.filesDir, "rootfs").takeIf { it.exists() }?.let { runCatching { rm(it) } }
        val inst = "pocket"
        val bind = "--bind ${q(apps.path + ":/apps")}"
        val root = File(rootfsDir, inst)
        val marker = File(root, ".pocketdock-ready")
        val installed = marker.isFile || File(root, "bin/sh").exists() || File(root, "usr/bin/env").exists()
        val guestEnv = buildString {
            env.forEach { (k, v) -> append(" --env ${q("$k=$v")}") }
            append(" --env ${q("TERM=xterm-256color")}")
        }
        val run = if (script == null)
            "pdn_run login $inst $bind$guestEnv"
        else
            "pdn_run exec $inst $bind$guestEnv -- /bin/sh -lc ${q(script)}"
        val install = "pdn_run install ${q(distro)} --name $inst --mirror auto && mkdir -p ${q(root.path)} && touch ${q(marker.path)}"
        val cmd = pdnCmd(c) + "; " + (if (installed) run else "$install && $run")
        return Pty.start(arrayOf("/system/bin/sh", "-c", cmd), hostEnv(c, rootfsDir, tmp))
    }

    fun rm(f: File) { ProcessBuilder("/system/bin/rm", "-rf", f.path).start().waitFor() }

    @Synchronized fun reset(c: Context) {
        rm(File(c.filesDir, "pdn"))
        rm(File(c.filesDir, "rootfs"))
        forget(c)
    }

    private fun pdnProcess(c: Context, vararg args: String): ProcessBuilder {
        val pdn = pdnBin(c)
        val pdnFile = File(pdn)
        val linker = File("/system/bin/linker64")
        val cmd = when {
            linker.canExecute() -> listOf(linker.path, pdn, *args)
            pdnFile.canExecute() -> listOf(pdn, *args)
            else -> listOf("/system/bin/linker64", pdn, *args)
        }
        val rootfsDir = File(c.filesDir, "pdn/rootfs")
        val tmp = File(c.cacheDir, "pdn-tmp").apply { mkdirs() }
        val p = ProcessBuilder(cmd)
        val env = p.environment()
        env["PDN_ROOTFS_DIR"] = rootfsDir.path
        env["PROOT_TMP_DIR"] = tmp.path
        env["PROOT_LOADER"] = loaderBin(c)
        env["PROOT_NO_SECCOMP"] = "1"
        env["TMPDIR"] = tmp.path
        env["HOME"] = c.filesDir.path
        env["PATH"] = "/system/bin:/system/xbin"
        env["TERM"] = "xterm-256color"
        env["LANG"] = "en_US.UTF-8"
        p.redirectErrorStream(true)
        return p
    }

    @Synchronized fun backup(c: Context, out: java.io.OutputStream) {
        val tmp = File(c.cacheDir, "pdn-tmp").apply { mkdirs() }
        val outFile = File(c.cacheDir, "pocketdock-env.tar.gz")
        outFile.delete()
        val proc = pdnProcess(c, "backup", "pocket", outFile.path).start()
        val msg = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { msg.take(200).ifBlank { "backup failed" } }
        outFile.inputStream().use { it.copyTo(out) }
        outFile.delete()
    }

    @Synchronized fun restore(c: Context, input: java.io.InputStream) {
        val rootfsDir = File(c.filesDir, "pdn/rootfs").apply { mkdirs() }
        val inFile = File(c.cacheDir, "pocketdock-env.tar.gz")
        inFile.outputStream().use { input.copyTo(it) }
        rm(File(rootfsDir, "pocket"))
        val proc = pdnProcess(c, "restore", "pocket", inFile.path).start()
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
class Term(private val activity: Activity, script: String?, env: Map<String, String>, val port: Int, private val file: File? = null, style: TermStyle = TermStyle("#000000", "#ECECF1", "#2a2a2a", "#444444", "#ECECF1", true), distro: String = "alpine") {
    val view = WebView(activity)
    @kotlin.jvm.Volatile var alive = true
        private set
    private var pid = 0
    private var fd: ParcelFileDescriptor? = null
    private var ready = false
    private var closed = false
    private var log = ByteArrayOutputStream()
    private var pendingCols = 0
    private var pendingRows = 0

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
            var pfd: ParcelFileDescriptor? = null
            try {
                val r = Linux.start(activity, script, env, distro)
                if (r.size < 2 || r[0] <= 0 || r[1] < 0) throw RuntimeException("Failed to start PTY")
                val f = ParcelFileDescriptor.adoptFd(r[1])
                pfd = f
                view.post {
                    if (closed) {
                        runCatching { Pty.stop(r[0]) }
                        runCatching { f.close() }
                    } else {
                        pid = r[0]
                        fd = f
                        if (pendingCols > 0 && pendingRows > 0) runCatching { Pty.resize(f.fd, pendingCols, pendingRows) }
                    }
                }
                ParcelFileDescriptor.AutoCloseInputStream(f.dup()).use { input ->
                    val buf = ByteArray(4096)
                    try {
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            val chunk = buf.copyOf(n)
                            view.post { output(chunk) }
                        }
                    } catch (_: java.io.IOException) {
                        // PTY master reads can throw EIO when the slave side closes.
                    }
                }
                view.post { alive = false; output("\r\n[process exited]\r\n".toByteArray()) }
            } catch (e: Exception) {
                runCatching { pfd?.close() }
                view.post { alive = false; output("\r\n${e.message}\r\n".toByteArray()) }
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
    @JavascriptInterface fun size(cols: Int, rows: Int) {
        view.post {
            pendingCols = cols
            pendingRows = rows
            fd?.let { runCatching { Pty.resize(it.fd, cols, rows) } }
        }
    }
    @JavascriptInterface fun send(s: String) {
        view.post {
            val f = fd ?: return@post
            if (alive) runCatching { java.io.FileOutputStream(f.fileDescriptor).write(s.toByteArray()) }
        }
    }
    @JavascriptInterface fun copy(text: String) {
        if (text.isEmpty()) return
        val clip = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clip.setPrimaryClip(ClipData.newPlainText("Terminal", text))
    }
    @JavascriptInterface fun paste(): String {
        val clip = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val item = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return ""
        return item.coerceToText(activity)?.toString().orEmpty()
    }

    fun close() {
        closed = true
        val p = pid
        pid = 0
        if (p > 0) runCatching { Pty.stop(p) }
        runCatching { fd?.close() }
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

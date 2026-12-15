package com.hayeco.flipspaces.platform.helper

import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Parcel
import android.os.Process
import com.hayeco.flipspaces.core.shell.HelperCallers
import com.hayeco.flipspaces.spatial.PanelHostService
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Unreleased (built-in shell helper, stage 1): the helper's own process. Pocket XR starts it over Wireless debugging
 * with `app_process` and this APK as class path ([com.hayeco.flipspaces.core.shell.HelperLaunch]), so it runs as the
 * shell user (uid 2000), like the Shizuku user service did. It hands its binder ([HelperService]) to Pocket XR through
 * [ShellHelperProvider], the way Shizuku hands its own over, then waits for calls until it is told to exit.
 *
 * Arguments: Pocket XR's package name, its uid (the only caller let in) and the versionCode it was started from.
 * Its lines go to stdout, which the start command sends to HelperLaunch.LOG_FILE, and are kept for
 * [IShellHelper.takeLogLines], so Pocket XR's own log (Send logs) has them.
 */
object HelperMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val packageName = args.getOrNull(0)
        val appUid = args.getOrNull(1)?.toIntOrNull()
        val versionCode = args.getOrNull(2)?.toIntOrNull() ?: 0
        if (packageName == null || appUid == null) {
            HelperLog.line("usage: HelperMain <package> <app uid> <versionCode>; got ${args.toList()}")
            exitProcess(2)
        }
        HelperLog.line("${com.hayeco.flipspaces.core.shell.HelperLaunch.STARTING_LINE}: pid ${Process.myPid()}, uid ${Process.myUid()}, Android ${Build.VERSION.SDK_INT}, for $packageName (uid $appUid), versionCode $versionCode")
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            HelperLog.line("helper crashed on ${t.name}: ${e.javaClass.name}: ${e.message}\n${e.stackTraceToString()}")
            exitProcess(1)
        }
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        val service = HelperService(appUid, versionCode)
        if (!handOver(packageName, appUid, service)) {
            HelperLog.line("helper exits: Pocket XR could not be reached")
            exitProcess(3)
        }
        Looper.loop()
    }

    /**
     * Hands the binder to Pocket XR. Pocket XR may be starting up itself (getContentProviderExternal starts its
     * process); a few tries. Fork: Pocket XR's reply carries a token of its process; when that process ends (swiped
     * away, Exit, killed), [appEnded] keeps the helper waiting for the next one, so a new start of Pocket XR finds the
     * helper again within a second instead of starting a new one over Wireless debugging.
     */
    private fun handOver(packageName: String, appUid: Int, service: HelperService): Boolean {
        for (attempt in 1..5) {
            val reply = runCatching { ProviderCall.sendBinder(packageName, appUid / 100_000, service) }
            if (reply.isSuccess) {
                val (text, token) = reply.getOrThrow()
                HelperLog.line("binder handed to $packageName (try $attempt): $text")
                if (token == null) {
                    HelperLog.line("no process token in the reply: the helper will not follow Pocket XR's next start")
                } else {
                    val linked = runCatching { token.linkToDeath({ appEnded(packageName, appUid, service) }, 0) }
                    if (linked.isFailure) appEnded(packageName, appUid, service)
                }
                return true
            }
            val e = reply.exceptionOrNull()
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            HelperLog.line("handing the binder to $packageName failed (try $attempt): ${cause?.javaClass?.name}: ${cause?.message}")
            Thread.sleep(500L * attempt)
        }
        return false
    }

    /**
     * Fork: Pocket XR's process ended. Its windows' displays are released (nothing is left on them), and the helper
     * looks once a second for Pocket XR's process to start again, then hands it the binder. It never starts Pocket XR
     * itself: the binder is only handed over once its process is running.
     */
    private fun appEnded(packageName: String, appUid: Int, service: HelperService) {
        HelperLog.line("Pocket XR's process ended: its windows' apps kept on the phone, its panel displays released; waiting for it to start again")
        service.keepAppsOnPhone()
        service.releasePanelHost()
        Thread({
            while (true) {
                Thread.sleep(REJOIN_POLL_MS)
                // Pocket XR installed again (an update, or a new build from Android Studio) moves its APK: this helper's
                // code is old then, so it ends, and the new Pocket XR starts its own.
                val apk = System.getProperty("java.class.path").orEmpty().split(':').firstOrNull().orEmpty()
                if (apk.isNotEmpty() && !java.io.File(apk).exists()) {
                    HelperLog.line("helper exits: the APK it was started from ($apk) is gone, Pocket XR was installed again")
                    exitProcess(0)
                }
                if (!running(packageName)) continue
                // Its process is up: a moment for its provider to be published.
                Thread.sleep(300L)
                if (handOver(packageName, appUid, service)) return@Thread
            }
        }, "helper-rejoin").apply {
            isDaemon = true
            start()
        }
    }

    private const val REJOIN_POLL_MS = 1_000L

    /** True when a process named [packageName] (Pocket XR's main process) is running. The shell may read every /proc entry. */
    private fun running(packageName: String): Boolean {
        val pids = java.io.File("/proc").list() ?: return false
        for (pid in pids) {
            if (pid.isEmpty() || !pid.all { it.isDigit() }) continue
            val name = runCatching { java.io.File("/proc/$pid/cmdline").readBytes() }.getOrNull() ?: continue
            val end = name.indexOf(0).let { if (it < 0) name.size else it }
            if (end == packageName.length && String(name, 0, end) == packageName) return true
        }
        return false
    }
}

/** The helper's lines: stdout (the log file) and a buffer Pocket XR takes. */
internal object HelperLog {
    private const val MAX = 500
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)

    @Synchronized
    fun line(text: String) {
        val stamped = "${time.format(Date())} $text"
        println(stamped)
        android.util.Log.i("FlipSpaces/ShellHelper", text)
        lines.addLast(stamped)
        while (lines.size > MAX) lines.removeFirst()
    }

    @Synchronized
    fun take(): Array<String> = lines.toTypedArray().also { lines.clear() }
}

/**
 * Calls Pocket XR's [ShellHelperProvider] from the shell's process, through ActivityManager's hidden
 * getContentProviderExternal (the shell holds ACCESS_CONTENT_PROVIDERS_EXTERNALLY), with the binder in the extras.
 * Shizuku's server reaches apps' ShizukuProvider the same way. Hidden APIs are open to app_process.
 */
internal object ProviderCall {
    private const val SHELL_PACKAGE = "com.android.shell"

    /** Returns Pocket XR's reply and (fork) the token of its process, which dies with it. */
    fun sendBinder(packageName: String, userId: Int, binder: IBinder): Pair<String, IBinder?> {
        val authority = ShellHelperProvider.authority(packageName)
        val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        val get = am.javaClass.methods.first { it.name == "getContentProviderExternal" && it.parameterTypes.size == 4 }
        val holder = get.invoke(am, authority, userId, null, "pocketxr-helper")
            ?: error("no provider $authority for user $userId (is Pocket XR installed for this user?)")
        val provider = holder.javaClass.getField("provider").get(holder) ?: error("provider holder for $authority is empty")
        try {
            val extras = Bundle().apply { putBinder(ShellHelperProvider.EXTRA_BINDER, binder) }
            val reply: Any? = if (Build.VERSION.SDK_INT >= 31) {
                val call = provider.javaClass.methods.first { it.name == "call" && it.parameterTypes.size == 5 }
                val source = android.content.AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PACKAGE).build()
                call.invoke(provider, source, authority, ShellHelperProvider.METHOD_HELPER, null, extras)
            } else {
                val call = provider.javaClass.methods.first { it.name == "call" && it.parameterTypes.size == 6 }
                call.invoke(provider, SHELL_PACKAGE, null, authority, ShellHelperProvider.METHOD_HELPER, null, extras)
            }
            val bundle = reply as? Bundle
            return (bundle?.getString(ShellHelperProvider.EXTRA_REPLY) ?: "no reply") to bundle?.getBinder(ShellHelperProvider.EXTRA_APP)
        } finally {
            runCatching {
                val remove = am.javaClass.methods.firstOrNull { it.name == "removeContentProviderExternalAsUser" && it.parameterTypes.size == 3 }
                if (remove != null) remove.invoke(am, authority, null, userId)
                else am.javaClass.methods.first { it.name == "removeContentProviderExternal" && it.parameterTypes.size == 2 }.invoke(am, authority, null)
            }
        }
    }
}

/** The helper's binder. Every call checks the caller is Pocket XR ([HelperCallers]). */
internal class HelperService(private val appUid: Int, private val versionCode: Int) : IShellHelper.Stub() {
    @Volatile private var panel: PanelHostService? = null

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val caller = Binder.getCallingUid()
        if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION && !HelperCallers.allowed(caller, appUid, Process.myUid())) {
            HelperLog.line("refused call $code from uid $caller")
            throw SecurityException("Pocket XR's shell helper only answers Pocket XR")
        }
        return super.onTransact(code, data, reply, flags)
    }

    override fun uid(): Int = Process.myUid()

    override fun versionCode(): Int = versionCode

    override fun newProcess(command: Array<String>): IShellProcess {
        HelperLog.line("process: ${command.joinToString(" ").take(200)}")
        return HelperProcess(Runtime.getRuntime().exec(command))
    }

    @Synchronized
    override fun panelHost(): IBinder {
        panel?.let { return it }
        HelperLog.line("panel host made")
        return PanelHostService().also {
            it.exitOnDestroy = false
            it.onlyCallerUid = appUid
            panel = it
        }
    }

    /** Fork: Pocket XR's process ended: the apps in its windows move to the phone, so they keep running ([PanelHostService.keepAppsOnPhone]). */
    @Synchronized
    fun keepAppsOnPhone() {
        val p = panel ?: return
        val ids = p.openDisplayIds()
        if (ids.isEmpty()) return
        runCatching { p.keepAppsOnPhone(ids) }
            .onSuccess { HelperLog.line(it) }
            .onFailure { HelperLog.line("keeping the windows' apps failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    @Synchronized
    override fun releasePanelHost() {
        val p = panel ?: return
        panel = null
        runCatching { p.destroy() }.onFailure { HelperLog.line("panel host release failed: ${it.javaClass.simpleName}: ${it.message}") }
        HelperLog.line("panel host released")
    }

    override fun takeLogLines(): Array<String> = HelperLog.take()

    override fun exit() {
        HelperLog.line("helper told to exit")
        releasePanelHost()
        // After the reply: a short wait, so the call returns before the process goes.
        Thread {
            Thread.sleep(200)
            exitProcess(0)
        }.start()
    }
}

/**
 * A shell process for Pocket XR: its streams go through pipes Pocket XR reads and writes ([RemoteProcess] there).
 * Pumped on threads of their own, stdin flushed per read, so a line-by-line helper (HeadStreamShell) gets each line.
 */
internal class HelperProcess(private val process: java.lang.Process) : IShellProcess.Stub() {
    private val out = ParcelFileDescriptor.createPipe()
    private val err = ParcelFileDescriptor.createPipe()
    private val input = ParcelFileDescriptor.createPipe()

    init {
        pump("out", process.inputStream, ParcelFileDescriptor.AutoCloseOutputStream(out[1]), flush = false)
        pump("err", process.errorStream, ParcelFileDescriptor.AutoCloseOutputStream(err[1]), flush = false)
        pump("in", ParcelFileDescriptor.AutoCloseInputStream(input[0]), process.outputStream, flush = true)
    }

    override fun stdout(): ParcelFileDescriptor = out[0]
    override fun stderr(): ParcelFileDescriptor = err[0]
    override fun stdin(): ParcelFileDescriptor = input[1]

    override fun exitValue(): Int = try {
        process.exitValue()
    } catch (_: IllegalThreadStateException) {
        Int.MIN_VALUE
    }

    override fun waitFor(): Int = process.waitFor()

    override fun destroy() {
        process.destroy()
        if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
    }

    private fun pump(name: String, from: InputStream, to: OutputStream, flush: Boolean) {
        Thread({
            try {
                val buffer = ByteArray(8192)
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    to.write(buffer, 0, n)
                    if (flush) to.flush()
                }
            } catch (_: Exception) {
                // The other end closed: the process ended, or Pocket XR let go of the stream.
            } finally {
                runCatching { to.close() }
                runCatching { from.close() }
            }
        }, "helper-pump-$name").apply {
            isDaemon = true
            start()
        }
    }
}

package com.hayeco.flipspaces.platform

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import com.hayeco.flipspaces.FlipSpacesApp
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.shell.ShellBackend
import com.hayeco.flipspaces.platform.helper.BuiltInShell
import com.hayeco.flipspaces.spatial.PanelHostService
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Unreleased (built-in shell helper, stage 1): the shell user (uid 2000), from whichever backend is chosen. [ShizukuShell]
 * is the Shizuku app, as before and still the default. [BuiltInShell] is Pocket XR's own helper, started over Wireless
 * debugging (Developer: "Built-in helper (test)"). [ShizukuBridge] and [com.hayeco.flipspaces.spatial.PanelHost] go
 * through [current], so the rest of the app is unchanged.
 */
interface ShellAccess {
    val backend: ShellBackend

    /** The four answers the app already reads (the built-in helper's mapped, [com.hayeco.flipspaces.core.shell.HelperStatus]). */
    fun status(context: Context): ShizukuStatus

    /** The shell side's uid (0 root, 2000 shell), or null when it is not running. */
    fun uid(): Int?

    /** Shizuku: its permission prompt. Built-in: the helper's setup screen. */
    fun requestPermission(context: Context)

    /** Starts [command] as the shell user. Throws when the backend cannot. */
    fun newProcess(command: Array<String>): Process

    /** Asks for the panel host; [connection] hears of it (on the main thread) as from bindService. */
    fun bindPanelHost(context: Context, connection: ServiceConnection, version: Int)

    /** Lets go of the panel host; with [remove], it is stopped (Shizuku also forgets its record). */
    fun unbindPanelHost(context: Context, connection: ServiceConnection, version: Int, remove: Boolean)

    /** True when the backend itself answers, so a stale panel record can be removed. */
    fun alive(): Boolean

    /** Hears when a backend comes up or goes away; the listener checks it is the [current] one. */
    interface Listener {
        fun available(backend: ShellBackend)
        fun lost(backend: ShellBackend)
    }

    companion object {
        private const val TAG = "FlipSpaces/Shell"
        private const val PREFS = "shell_access"
        private const val KEY_BACKEND = "backend"

        @Volatile private var chosen: ShellBackend? = null
        private val listeners = CopyOnWriteArrayList<Listener>()
        @Volatile private var hooked = false

        fun backend(context: Context = FlipSpacesApp.app): ShellBackend =
            chosen ?: ShellBackend.parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BACKEND, null))
                .also { chosen = it }

        fun current(context: Context = FlipSpacesApp.app): ShellAccess = of(backend(context))

        fun of(backend: ShellBackend): ShellAccess = when (backend) {
            ShellBackend.SHIZUKU -> ShizukuShell
            ShellBackend.BUILT_IN -> BuiltInShell
        }

        /** The setup screen's switch. The next Space binds the chosen backend's panel host. */
        fun choose(context: Context, backend: ShellBackend) {
            val before = backend(context)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_BACKEND, backend.name).apply()
            chosen = backend
            Log.i(TAG, "shell backend: ${before.name} -> ${backend.name}")
            if (before != backend) listeners.forEach { it.lost(before) }
            if (current(context).status(context) == ShizukuStatus.READY) listeners.forEach { it.available(backend) }
        }

        fun addListener(listener: Listener) {
            if (!hooked) {
                hooked = true
                runCatching {
                    Shizuku.addBinderReceivedListener { listeners.forEach { it.available(ShellBackend.SHIZUKU) } }
                    Shizuku.addBinderDeadListener { listeners.forEach { it.lost(ShellBackend.SHIZUKU) } }
                }
                BuiltInShell.onAvailable = { listeners.forEach { it.available(ShellBackend.BUILT_IN) } }
                BuiltInShell.onLost = { listeners.forEach { it.lost(ShellBackend.BUILT_IN) } }
            }
            listeners.addIfAbsent(listener)
        }
    }
}

/** The Shizuku app as the shell backend: what ShizukuBridge and PanelHost did before. */
object ShizukuShell : ShellAccess {
    private const val REQUEST_CODE = 4107

    override val backend = ShellBackend.SHIZUKU

    override fun status(context: Context): ShizukuStatus {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!running) return if (installed(context)) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        return if (granted) ShizukuStatus.READY else ShizukuStatus.NO_PERMISSION
    }

    override fun uid(): Int? {
        if (!alive()) return null
        return runCatching { Shizuku.getUid() }.getOrNull()?.takeIf { it >= 0 }
    }

    override fun requestPermission(context: Context) {
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    /** Shizuku.newProcess is private in API 13; it is a library method, not a hidden platform API. */
    override fun newProcess(command: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, command, null, null) as Process
    }

    /** The same arguments each time: Shizuku keys its record of the service by them. */
    private fun serviceArgs(context: Context, version: Int): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(ComponentName(context.packageName, PanelHostService::class.java.name))
            .daemon(false)
            .processNameSuffix("panels")
            .debuggable(false)
            .version(version)

    override fun bindPanelHost(context: Context, connection: ServiceConnection, version: Int) {
        Shizuku.bindUserService(serviceArgs(context, version), connection)
    }

    override fun unbindPanelHost(context: Context, connection: ServiceConnection, version: Int, remove: Boolean) {
        Shizuku.unbindUserService(serviceArgs(context, version), connection, remove)
    }

    override fun alive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun installed(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(ShizukuBridge.PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

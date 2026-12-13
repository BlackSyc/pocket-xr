package com.hayeco.flipspaces.platform.helper

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.annotation.StringRes
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.shell.HelperStartFailure
import com.hayeco.flipspaces.core.shell.HelperStartFix
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.platform.ShellAccess

/**
 * Unreleased (built-in helper, stage 2): the one-tap fixes outside the tour and the setup screen (the flat home's
 * banner, the trackpad's note, the Spatial windows screen) when Pocket XR's own helper is the backend, instead of
 * opening Shizuku or its Play page. After a phone restart the helper is stopped, so "Start helper" is the common one.
 */
object HelperFix {
    private const val TAG = "FlipSpaces/ShellHelper"

    /** Discovery, connecting and the helper's answer take up to about 35 s ([BuiltInShell]); a little more here. */
    private const val START_WAIT_MS = 45_000L

    private val main = Handler(Looper.getMainLooper())

    /** [shizuku] or [helper] (string resources), for the backend in use. */
    @StringRes
    fun res(@StringRes shizuku: Int, @StringRes helper: Int): Int = if (ShellAccess.builtIn()) helper else shizuku

    /**
     * "Start helper": starts it over Wireless debugging. Not paired yet: the setup screen. When the start fails because
     * Wireless debugging is off (or the phone is off Wi-Fi), Wireless debugging opens with a note to turn it on; any
     * other failure opens the setup screen, which shows the problem in full and has Send logs.
     */
    fun start(context: Context) {
        val app = context.applicationContext
        if (!BuiltInShell.paired(app)) {
            Log.i(TAG, "one-tap start: not paired, opening the setup screen")
            openSetup(app)
            return
        }
        if (BuiltInShell.helperStatus(app) == HelperStatus.RUNNING) {
            Log.i(TAG, "one-tap start: the helper is already running")
            return
        }
        Log.i(TAG, "one-tap start")
        toast(app, R.string.helper_fix_starting)
        BuiltInShell.start(app)
        Thread({
            // start() marks it STARTING at once and refreshes the status when it ends, whichever way.
            val deadline = SystemClock.uptimeMillis() + START_WAIT_MS
            while (BuiltInShell.statusFlow.value == HelperStatus.STARTING && SystemClock.uptimeMillis() < deadline) {
                runCatching { Thread.sleep(250) }
            }
            val status = BuiltInShell.helperStatus(app)
            if (status == HelperStatus.RUNNING) {
                Log.i(TAG, "one-tap start: running")
                main.post { toast(app, R.string.helper_fix_started) }
                return@Thread
            }
            if (status == HelperStatus.STARTING) {
                Log.w(TAG, "one-tap start: still starting after ${START_WAIT_MS / 1000} s; left to finish")
                return@Thread
            }
            val problem = BuiltInShell.problem.value
            val fix = HelperStartFailure.fixFor(problem)
            Log.w(TAG, "one-tap start failed (${problem ?: "no problem given"}): $fix")
            main.post {
                when (fix) {
                    HelperStartFix.WIRELESS_DEBUGGING -> {
                        toast(app, R.string.helper_fix_wireless_off)
                        openWirelessDebugging(app)
                    }
                    HelperStartFix.SET_UP, HelperStartFix.NONE -> openSetup(app)
                }
            }
        }, "helper-fix").apply { isDaemon = true }.start()
    }

    /** "Set up helper": the helper's setup screen, on the phone. */
    fun openSetup(context: Context) {
        startOnPhone(context, Intent(context, ShellHelperActivity::class.java))
    }

    /**
     * Developer options, asked to scroll to Wireless debugging (phones that ignore the key just open Developer options).
     * The same as the setup screen's own button (ShellHelperActivity.openDeveloperOptions, private there).
     */
    fun openWirelessDebugging(context: Context) {
        val key = "toggle_adb_wireless"
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(":settings:fragment_args_key", key)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
        if (!startOnPhone(context, intent)) startOnPhone(context, Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
    }

    /** On the phone's own screen: the tap may come from the trackpad on the cover screen or from the glasses. */
    private fun startOnPhone(context: Context, intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle())
        true
    } catch (e: Exception) {
        Log.w(TAG, "could not open ${intent.component?.shortClassName ?: intent.action}: ${e.javaClass.simpleName}: ${e.message}")
        false
    }

    private fun toast(context: Context, @StringRes text: Int) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}

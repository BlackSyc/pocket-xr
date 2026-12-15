package com.hayeco.flipspaces

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

/**
 * Fork: swiping Pocket XR away in the phone's Recents quits it, glasses and all. The Space runs in a task of its own on
 * the glasses (kept out of Recents), so a swipe used to close only the phone's trackpad and leave the Space up.
 *
 * Started while the Space is up (SpaceActivity); Android calls [onTaskRemoved] when one of the app's tasks goes. It is a
 * swipe when the task was one of the phone's own screens (in Recents, the app's default or the trackpad's task), it was
 * not Pocket XR removing it itself ([ownRemoval]), and a moment later it is gone from Recents too (a screen that only
 * finished, with Back, leaves its task listed there). Then it is [AppExit.exit], which also puts the glasses back to
 * showing the phone's screen.
 */
class RecentsWatchService : Service() {
    private val main = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val component = rootIntent?.component ?: return
        if (AppExit.exited) return
        if (SystemClock.uptimeMillis() < ownRemovalUntilMs) {
            Log.i(TAG, "task of ${component.shortClassName} removed by Pocket XR itself: not a swipe")
            return
        }
        if (!phoneScreen(this, component)) return
        val app = applicationContext
        main.postDelayed({
            val stillListed = runCatching {
                app.getSystemService(ActivityManager::class.java)?.appTasks?.any { it.taskInfo?.baseIntent?.component == component }
            }.getOrNull() ?: false
            if (stillListed) {
                Log.i(TAG, "task of ${component.shortClassName} ended but is still in Recents: not a swipe")
            } else if (!AppExit.exited) {
                Log.i(TAG, "task of ${component.shortClassName} swiped away in Recents: quitting Pocket XR")
                AppExit.exit(app, "swiped away in Recents")
            }
        }, CHECK_MS)
    }

    companion object {
        private const val TAG = "FlipSpaces/Mode"
        private const val CHECK_MS = 300L
        private const val OWN_REMOVAL_MS = 2_000L

        @Volatile private var ownRemovalUntilMs = 0L

        /** Pocket XR is about to remove one of its own phone tasks (the trackpad moving screens): not a swipe. */
        fun ownRemoval() {
            ownRemovalUntilMs = SystemClock.uptimeMillis() + OWN_REMOVAL_MS
        }

        fun start(context: Context) {
            runCatching { context.startService(Intent(context, RecentsWatchService::class.java)) }
                .onFailure { Log.w(TAG, "Recents watch not started: ${it.javaClass.simpleName}: ${it.message}") }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, RecentsWatchService::class.java)) }
        }

        /** One of the phone's own screens: listed in Recents, in the app's default task or the trackpad's. */
        private fun phoneScreen(context: Context, component: ComponentName): Boolean {
            if (component.packageName != context.packageName) return false
            val info = runCatching { context.packageManager.getActivityInfo(component, 0) }.getOrNull() ?: return false
            if (info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0) return false
            val affinity = info.taskAffinity ?: return false
            return affinity == context.packageName || affinity == "com.hayeco.flipspaces.trackpad"
        }
    }
}

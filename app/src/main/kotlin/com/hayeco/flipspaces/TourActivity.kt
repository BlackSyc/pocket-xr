package com.hayeco.flipspaces

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.hayeco.flipspaces.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hayeco.flipspaces.core.AddonSetup
import com.hayeco.flipspaces.core.DisplaySelector
import com.hayeco.flipspaces.core.GlassesState
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.HelperTour
import com.hayeco.flipspaces.core.shell.ShellBackend
import com.hayeco.flipspaces.core.hands.GlassesUsb
import com.hayeco.flipspaces.core.spatial.GlassesModel
import com.hayeco.flipspaces.core.spatial.GlassesSetup
import com.hayeco.flipspaces.core.tutorial.Tour
import com.hayeco.flipspaces.platform.AddonInstaller
import com.hayeco.flipspaces.platform.DisplayMonitor
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.platform.ShizukuBridge
import com.hayeco.flipspaces.platform.helper.AdbPairing
import com.hayeco.flipspaces.platform.helper.BuiltInShell
import com.hayeco.flipspaces.spatial.SpaceStore
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import com.hayeco.flipspaces.ui.tour.TourScreen
import com.hayeco.flipspaces.ui.tour.TourState
import kotlinx.coroutines.delay

/**
 * 1.5.0 (Mike, 15 November 2026: a tutorial new users see after installing, and can reopen whenever they want): the
 * tour, full screen on the phone (docs/TUTORIAL.md). The trackpad opens it once on a new install ([Tour.onTrackpadOpen]);
 * the Menu's and Settings' "Tour of Pocket XR" open it at any time. It reads what this phone has now (glasses, Shizuku,
 * the add-on) and never waits for any of it: every step has Skip, Back and Next.
 */
class TourActivity : ComponentActivity() {
    private val monitor by lazy { DisplayMonitor(this) }
    private val displaysFlow by lazy { monitor.displays() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A dark page whatever the phone's theme: light icons in the status bar.
        val bars = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        if (savedInstanceState == null) {
            // However it was opened, it has been seen now: the offer to someone updating is not made after this.
            TourPrefs(this).apply { memory = Tour.afterOpenedByUser(memory) }
            Log.i(TAG, "tour opened")
        }
        val first = intent?.getStringExtra(EXTRA_STEP)?.let { name -> Tour.STEPS.firstOrNull { it.name == name } } ?: Tour.STEPS.first()
        val spatialMouse = getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) != null
        setContent {
            FlipSpacesTheme {
                var step by rememberSaveable { mutableStateOf(first) }
                val displays by displaysFlow.collectAsStateWithLifecycle(monitor.snapshot())
                val choices by SpacesState.choices.collectAsStateWithLifecycle()
                val glasses = DisplaySelector.state(displays, choices.preferredDisplayId) as? GlassesState.Connected

                // Shizuku and the add-on are asked again when the screen comes back (from their own apps or Android's
                // settings) and, on the steps that show them, about once a second.
                var asked by remember { mutableIntStateOf(0) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    AddonInstaller.resumed(this@TourActivity)
                    asked++
                }
                LaunchedEffect(step) {
                    while (step == Tour.Step.SETUP || step == Tour.Step.DONE) {
                        delay(POLL_MS)
                        asked++
                    }
                }
                DisposableEffect(Unit) {
                    val changed: () -> Unit = { asked++ }
                    AddonInstaller.listen(changed)
                    onDispose { AddonInstaller.unlisten(changed) }
                }
                val shizuku = remember(asked) { debugShizuku() ?: ShizukuBridge.status(this@TourActivity) }
                // 1.6.79 (issue #273): Shizuku as root is not Ready where root can open no window.
                val shizukuRoot = remember(asked, shizuku) {
                    debugShizukuRoot() ?: (shizuku == ShizukuStatus.READY && Tour.shizukuRootBlocks(ShizukuBridge.uid(), Build.VERSION.SDK_INT))
                }
                LaunchedEffect(shizukuRoot) { if (shizukuRoot) Log.i(TAG, "tour: Shizuku runs as root on Android ${Build.VERSION.SDK_INT}, so no window can open") }
                // Unreleased (built-in helper, stage 2): with Pocket XR's own helper as the backend the setup step guides
                // its pairing here instead of sending people to install Shizuku. Its status is asked again with the rest,
                // and Developer options and Wireless debugging are read from Android's settings where they can be.
                val builtIn = remember(asked) { debugHelper() != null || ShellAccess.builtIn(this@TourActivity) }
                val helperStatus by BuiltInShell.statusFlow.collectAsStateWithLifecycle()
                LaunchedEffect(asked) { BuiltInShell.refresh(this@TourActivity) }
                val helper = remember(asked, helperStatus, builtIn) {
                    if (!builtIn) null
                    else HelperTour.Facts(
                        developerOptions = globalFlag(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
                        wirelessDebugging = globalFlag(ADB_WIFI_ENABLED),
                        status = debugHelper() ?: helperStatus,
                    )
                }
                val addon = remember(asked) { AddonInstaller.step(this@TourActivity) }
                val model = remember(asked, glasses?.display?.id) { debugModel() ?: knownModel() }
                // This copy's own Space on the glasses, asked again with the rest: another copy's Space does not count.
                // Without Shizuku the button puts the flat home on the glasses, not the Space; that display then counts as
                // opened too (the step still lists Shizuku), so a tap that worked never looks as if it did nothing.
                var openedOn by rememberSaveable { mutableStateOf<Int?>(null) }
                val spaceUp = remember(asked, glasses?.display?.id, openedOn) {
                    debugSpace() ?: (glasses != null && (
                        com.hayeco.flipspaces.spatial.SpaceActivity.runningOn(glasses.display.id) != null ||
                            com.hayeco.flipspaces.spatial.SpaceSession.active || openedOn == glasses.display.id
                        ))
                }
                val state = TourState(
                    glassesConnected = debugConnected() ?: (glasses != null),
                    glassesName = glasses?.display?.kindLabel.takeIf { debugConnected() != false },
                    model = model,
                    shizuku = shizuku,
                    shizukuRoot = shizukuRoot,
                    helper = helper,
                    spaceUp = spaceUp,
                    addon = addon,
                    spatialMouse = spatialMouse,
                    reducedMotion = animationsRemoved(this@TourActivity),
                )
                BackHandler(enabled = !Tour.isFirst(step)) { step = Tour.move(step, -1) }
                TourScreen(
                    step = step,
                    state = state,
                    onStep = { step = it },
                    onClose = {
                        Log.i(TAG, "tour closed at ${step.name}")
                        finish()
                    },
                    onShizuku = { action -> shizukuAction(action); asked++ },
                    onAddon = { action -> AddonInstaller.run(this@TourActivity, action); asked++ },
                    onOpenSpace = {
                        // As Pocket XR Settings' "Show on glasses" does; what Android answers is logged, and the step
                        // shows by itself whether the Space came up.
                        val failure = glasses?.let { SpaceRouting.openOnGlasses(this@TourActivity, it.display, "the tour") }
                        Log.i(TAG, "tour: open the Space: ${failure ?: if (glasses != null) "asked" else "no glasses"}")
                        failure?.let { android.widget.Toast.makeText(this@TourActivity, it, android.widget.Toast.LENGTH_LONG).show() }
                        if (failure == null) openedOn = glasses?.display?.id
                        asked++
                    },
                    onHelper = { action -> helperAction(action); asked++ },
                )
            }
        }
    }

    /** The XREAL glasses on USB now, else the glasses the Space last ran on; null when none are known. */
    private fun knownModel(): GlassesModel? {
        val plugged = runCatching {
            val usb = getSystemService(android.hardware.usb.UsbManager::class.java)
            usb?.deviceList?.values?.firstOrNull { GlassesUsb.isXreal(it.vendorId) }?.let { GlassesSetup.plugged(it.productId, it.productName) }
        }.getOrNull()
        return plugged ?: SpaceStore(this).model.takeIf { it != GlassesModel.UNKNOWN }
    }

    private fun shizukuAction(action: Tour.ShizukuAction) {
        Log.i(TAG, "tour: Shizuku $action")
        when (action) {
            Tour.ShizukuAction.GET -> open(Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_PAGE)))
            Tour.ShizukuAction.OPEN -> packageManager.getLaunchIntentForPackage(ShizukuBridge.PACKAGE)?.let { open(it) }
                ?: open(Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_PAGE)))
            Tour.ShizukuAction.ALLOW -> ShizukuBridge.requestPermission()
            Tour.ShizukuAction.NONE -> Unit
        }
    }

    private fun helperAction(action: HelperTour.Action) {
        Log.i(TAG, "tour: helper $action")
        when (action) {
            HelperTour.Action.OPEN_ABOUT_PHONE -> open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
            HelperTour.Action.OPEN_DEVELOPER_OPTIONS -> openDeveloperOptions(highlightWireless = false)
            HelperTour.Action.OPEN_WIRELESS_DEBUGGING -> openDeveloperOptions(highlightWireless = true)
            HelperTour.Action.PAIR -> {
                // The code is typed into a notification, so it has to be allowed to show (Android 13 and up).
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    Log.i(TAG, "tour: asking for the notification permission before pairing")
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
                }
                AdbPairing.begin(this)
                openDeveloperOptions(highlightWireless = true)
            }
            HelperTour.Action.START -> BuiltInShell.start(this)
            HelperTour.Action.USE_SHIZUKU -> ShellAccess.choose(this, ShellBackend.SHIZUKU)
            HelperTour.Action.USE_HELPER -> ShellAccess.choose(this, ShellBackend.BUILT_IN)
        }
    }

    /**
     * Developer options; with [highlightWireless], scrolled to Wireless debugging where Settings honours the key. As the
     * helper's setup screen does ([com.hayeco.flipspaces.platform.helper.ShellHelperActivity]); kept apart so the two
     * screens can change separately for now. Falls back to About phone where Developer options do not open.
     */
    private fun openDeveloperOptions(highlightWireless: Boolean) {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (highlightWireless) {
            val key = "toggle_adb_wireless"
            intent.putExtra(":settings:fragment_args_key", key)
            intent.putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
        }
        runCatching { startActivity(intent) }
            .onFailure {
                Log.w(TAG, "tour: Developer options did not open: ${it.javaClass.simpleName}: ${it.message}")
                open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
            }
    }

    /** A 0/1 global setting, or null when it is missing or this app may not read it (some phones hide Wireless debugging's). */
    private fun globalFlag(name: String): Boolean? = runCatching {
        Settings.Global.getInt(contentResolver, name, -1).takeIf { it >= 0 }?.let { it != 0 }
    }.getOrNull()

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Log.i(TAG, "tour: nothing opens $intent")
        }
    }

    // The tour's states for a screenshot on an emulator, where there are no glasses and no Shizuku. Debug builds only.
    private fun debugShizukuRoot(): Boolean? =
        if (BuildConfig.DEBUG && intent?.hasExtra("debug_shizuku_root") == true) intent.getBooleanExtra("debug_shizuku_root", false) else null

    private fun debugShizuku(): ShizukuStatus? =
        if (BuildConfig.DEBUG) intent?.getStringExtra("debug_shizuku")?.let { name -> ShizukuStatus.entries.firstOrNull { it.name == name } } else null

    private fun debugHelper(): HelperStatus? =
        if (BuildConfig.DEBUG) intent?.getStringExtra("debug_helper")?.let { name -> HelperStatus.entries.firstOrNull { it.name == name } } else null

    private fun debugModel(): GlassesModel? =
        if (BuildConfig.DEBUG) intent?.getStringExtra("debug_model")?.let { name -> GlassesModel.entries.firstOrNull { it.name == name } } else null

    private fun debugSpace(): Boolean? =
        if (BuildConfig.DEBUG && intent?.hasExtra("debug_space") == true) intent.getBooleanExtra("debug_space", false) else null

    private fun debugConnected(): Boolean? =
        if (BuildConfig.DEBUG && intent?.hasExtra("debug_connected") == true) intent.getBooleanExtra("debug_connected", false) else null

    companion object {
        private const val TAG = "FlipSpaces/Tour"
        private const val POLL_MS = 800L
        private const val NOTIFICATION_REQUEST = 4110

        /** Settings.Global.ADB_WIFI_ENABLED, hidden from apps' SDK: Wireless debugging's switch. */
        private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

        /** Shizuku's own download page, which the README's setup links to. */
        const val SHIZUKU_PAGE = "https://shizuku.rikka.app/download/"

        /** The step to open at ([Tour.Step]'s name); the first without it. */
        const val EXTRA_STEP = "com.hayeco.flipspaces.extra.TOUR_STEP"

        /** Android's "Remove animations" (or an animator scale of 0): the tour shows stills. */
        fun animationsRemoved(context: Context): Boolean =
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/**
 * What the phone remembers about the tour ([Tour.Memory]), in the trackpad's preferences so Save settings to a file
 * carries it to a new install. "IntroShown" is the old first-run flag, kept under its key.
 */
class TourPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("trackpad", Context.MODE_PRIVATE)

    var memory: Tour.Memory
        get() = Tour.Memory(
            arrival = Tour.Arrival.entries.firstOrNull { it.name == prefs.getString(KEY_ARRIVAL, null) },
            gestureCardsShown = prefs.getBoolean(KEY_INTRO, false),
            seen = prefs.getBoolean(KEY_SEEN, false),
            offerAnswered = prefs.getBoolean(KEY_OFFER, false),
        )
        set(value) {
            prefs.edit()
                .putString(KEY_ARRIVAL, value.arrival?.name)
                .putBoolean(KEY_INTRO, value.gestureCardsShown)
                .putBoolean(KEY_SEEN, value.seen)
                .putBoolean(KEY_OFFER, value.offerAnswered)
                .apply()
        }

    companion object {
        private const val KEY_INTRO = "IntroShown"
        private const val KEY_ARRIVAL = "TourArrival"
        private const val KEY_SEEN = "TourSeen"
        private const val KEY_OFFER = "TourOfferAnswered"
    }
}

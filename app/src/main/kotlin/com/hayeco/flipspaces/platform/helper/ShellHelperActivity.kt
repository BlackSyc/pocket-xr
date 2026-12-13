package com.hayeco.flipspaces.platform.helper

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.SendLogs
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.ShellBackend
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.ui.FlipSpacesTheme

/**
 * Unreleased (built-in shell helper, stage 1): the setup screen. Opens Developer options and Wireless debugging,
 * pairs ([AdbPairing]), starts and stops the helper ([BuiltInShell]), and switches between it and Shizuku. Reached
 * from [BuiltInShell.requestPermission] when the helper is chosen but not running.
 * Unreleased (built-in helper, stage 2): the helper is the default, so this is "Pocket XR helper", a row of the main
 * Settings list; Shizuku is a secondary choice for someone who already uses it. English until the translations.
 */
class ShellHelperActivity : ComponentActivity() {
    private val tag = "FlipSpaces/ShellHelper"
    private var usingHelper by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        usingHelper = ShellAccess.builtIn(this)
        setContent {
            FlipSpacesTheme {
                val status by BuiltInShell.statusFlow.collectAsStateWithLifecycle()
                val problem by BuiltInShell.problem.collectAsStateWithLifecycle()
                Surface(Modifier.fillMaxSize()) {
                    Screen(status, problem)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        BuiltInShell.refresh(this)
        BuiltInShell.pullLog()
        // Stage 2: the choice can change elsewhere (or be made on first use), so it is read again on each return.
        usingHelper = ShellAccess.builtIn(this)
    }

    @Composable
    private fun Screen(status: HelperStatus, problem: String?) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.shell_helper_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.shell_helper_intro), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.shell_helper_tried), style = MaterialTheme.typography.bodySmall)
            // Stage 2: with Shizuku chosen, say so first, with the way back to the helper; the steps stay below so it can
            // be paired before switching.
            if (!usingHelper) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.shell_helper_using_shizuku), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { choose(ShellBackend.BUILT_IN) }) { Text(stringResource(R.string.shell_helper_use_helper)) }
                    }
                }
            }
            Text(stringResource(statusText(status)), style = MaterialTheme.typography.titleMedium)

            Step(stringResource(R.string.shell_helper_step_developer)) {
                OutlinedButton(onClick = { openDeveloperOptions(highlightWireless = false) }) { Text(stringResource(R.string.shell_helper_open_developer)) }
            }
            Step(stringResource(R.string.shell_helper_step_wireless)) {
                OutlinedButton(onClick = { openDeveloperOptions(highlightWireless = true) }) { Text(stringResource(R.string.shell_helper_open_wireless)) }
            }
            Step(stringResource(R.string.shell_helper_step_pair)) {
                Button(onClick = { pair() }) { Text(stringResource(R.string.shell_helper_pair)) }
            }
            Step(stringResource(R.string.shell_helper_step_start)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { BuiltInShell.start(this@ShellHelperActivity) }, enabled = status == HelperStatus.STOPPED) {
                        Text(stringResource(R.string.shell_helper_start))
                    }
                    OutlinedButton(onClick = { BuiltInShell.stop(this@ShellHelperActivity) }, enabled = status == HelperStatus.RUNNING) {
                        Text(stringResource(R.string.shell_helper_stop))
                    }
                }
                // Stage 2: the helper does not survive a restart; the pairing does.
                Text(stringResource(R.string.shell_helper_restart_note), style = MaterialTheme.typography.bodySmall)
            }
            if (problem != null) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.shell_helper_problem), style = MaterialTheme.typography.titleMedium)
                        SelectionContainer { Text(problem, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { SendLogs.send(this@ShellHelperActivity, this@ShellHelperActivity) }) { Text(stringResource(R.string.shell_helper_send_logs)) }
                TextButton(onClick = { BuiltInShell.forget(this@ShellHelperActivity) }, enabled = status != HelperStatus.NOT_PAIRED) {
                    Text(stringResource(R.string.shell_helper_forget))
                }
            }
            // Stage 2: Shizuku is the secondary choice, last, for someone who already has it set up.
            if (usingHelper) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.shell_helper_shizuku_hint), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { choose(ShellBackend.SHIZUKU) }) { Text(stringResource(R.string.shell_helper_use_shizuku)) }
                }
            }
        }
    }

    private fun choose(backend: ShellBackend) {
        ShellAccess.choose(this, backend)
        usingHelper = backend == ShellBackend.BUILT_IN
    }

    @Composable
    private fun Step(text: String, action: @Composable () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                action()
            }
        }
    }

    private fun statusText(status: HelperStatus): Int = when (status) {
        HelperStatus.NOT_PAIRED -> R.string.shell_helper_status_not_paired
        HelperStatus.STOPPED -> R.string.shell_helper_status_stopped
        HelperStatus.STARTING -> R.string.shell_helper_status_starting
        HelperStatus.RUNNING -> R.string.shell_helper_status_running
    }

    private fun pair() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Log.i(tag, "pairing: asking for the notification permission first (the code is typed into a notification)")
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4109)
        }
        AdbPairing.begin(this)
        openDeveloperOptions(highlightWireless = true)
    }

    /**
     * Developer options; with [highlightWireless], Settings is asked to scroll to Wireless debugging (the key Settings
     * uses for it; phones that ignore it just open Developer options).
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
                Log.w(tag, "Developer options did not open: ${it.javaClass.simpleName}: ${it.message}")
                runCatching { startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
    }
}

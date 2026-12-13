package com.hayeco.flipspaces.ui.tour

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.HelperTour

/**
 * Unreleased (built-in helper, stage 2): the setup step's row for Pocket XR's own helper, where the Shizuku row was.
 * The row ticks when the helper runs; under it the four steps tick as the phone shows them done ([HelperTour]), the one
 * to do now is lit, and each undone step has its own button, so the whole setup happens from here.
 */
@Composable
internal fun HelperSetupRow(facts: HelperTour.Facts, reduced: Boolean, onHelper: (HelperTour.Action) -> Unit) {
    val ready = HelperTour.ready(facts)
    SetupRow(
        done = ready,
        title = stringResource(R.string.tour_helper),
        line = stringResource(
            when (facts.status) {
                HelperStatus.NOT_PAIRED -> R.string.tour_helper_not_paired
                HelperStatus.STOPPED -> R.string.tour_helper_stopped
                HelperStatus.STARTING -> R.string.tour_helper_starting
                HelperStatus.RUNNING -> R.string.tour_helper_running
            },
        ),
        detail = if (ready) null else stringResource(R.string.tour_helper_what),
        reduced = reduced,
        // Like Shizuku started with Wireless debugging, the helper stops when the phone restarts.
        footnote = if (ready) stringResource(R.string.tour_helper_after_restart) else null,
    )
    if (!ready) {
        val current = HelperTour.current(facts)
        Column(Modifier.padding(start = 52.dp, end = 16.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HelperTour.Step.entries.forEach { step ->
                val action = HelperTour.action(step, facts)
                HelperStepLine(
                    number = step.ordinal + 1,
                    text = stringResource(stepWords(step)),
                    done = HelperTour.done(step, facts),
                    lit = step == current,
                    button = action?.let { a -> stringResource(actionWords(a)) to { onHelper(a) } },
                )
            }
        }
        // For someone who already has Shizuku set up: back to the Shizuku row, as before stage 2.
        TextButton(onClick = { onHelper(HelperTour.Action.USE_SHIZUKU) }, modifier = Modifier.padding(start = 40.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.tour_helper_use_shizuku), color = Ink2, fontSize = 13.sp)
        }
    }
}

/** Under the Shizuku row: the way back to Pocket XR's own helper. */
@Composable
internal fun UseHelperLink(onHelper: (HelperTour.Action) -> Unit) {
    TextButton(onClick = { onHelper(HelperTour.Action.USE_HELPER) }, modifier = Modifier.padding(start = 40.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.tour_helper_use_own), color = Ink2, fontSize = 13.sp)
    }
}

/** A numbered step: a tick once done, the accent while it is the one to do now, and its button under it. */
@Composable
private fun HelperStepLine(number: Int, text: String, done: Boolean, lit: Boolean, button: Pair<String, () -> Unit>?) {
    val on by animateFloatAsState(if (lit || done) 1f else 0f, tween(if (lit || done) ENTER_MS else EXIT_MS, easing = EnterEasing), label = "helper step")
    val tick by animateFloatAsState(if (done) 1f else 0f, tween(ENTER_MS, easing = EnterEasing), label = "helper step tick")
    val doneWord = stringResource(R.string.tour_setup_done)
    Column {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (done) stateDescription = doneWord }, verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 1.dp).size(22.dp).clip(CircleShape).background(mix(Color(Look.GLASS_HOVER), Accent, on)), contentAlignment = Alignment.Center) {
                if (tick > 0.01f) {
                    Canvas(Modifier.size(22.dp)) { tickRing(Offset(size.width / 2f, size.height / 2f), size.width * 0.36f, 0f, tick, Color.White, widthDp = 2f) }
                } else {
                    Text("$number", color = mix(Ink2, Color.White, on), fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clearAndSetSemantics { })
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(text, color = if (done) Ink3 else mix(Ink2, Ink, on), fontSize = 14.sp, lineHeight = 20.sp)
        }
        if (button != null) {
            // The step to do now has the filled button; the others are there too, for phones that report a step wrongly.
            PillButton(button.first, primary = lit, modifier = Modifier.padding(start = 34.dp, top = 6.dp), onClick = button.second)
        }
    }
}

private fun stepWords(step: HelperTour.Step): Int = when (step) {
    HelperTour.Step.DEVELOPER_OPTIONS -> R.string.tour_helper_step_developer
    HelperTour.Step.WIRELESS_DEBUGGING -> R.string.tour_helper_step_wireless
    HelperTour.Step.PAIR -> R.string.tour_helper_step_pair
    HelperTour.Step.START -> R.string.tour_helper_step_start
}

private fun actionWords(action: HelperTour.Action): Int = when (action) {
    HelperTour.Action.OPEN_ABOUT_PHONE -> R.string.tour_helper_open_about
    HelperTour.Action.OPEN_DEVELOPER_OPTIONS -> R.string.tour_helper_open_developer
    HelperTour.Action.OPEN_WIRELESS_DEBUGGING -> R.string.tour_helper_open_wireless
    HelperTour.Action.PAIR -> R.string.tour_helper_pair
    HelperTour.Action.START -> R.string.tour_helper_start
    HelperTour.Action.USE_SHIZUKU -> R.string.tour_helper_use_shizuku
    HelperTour.Action.USE_HELPER -> R.string.tour_helper_use_own
}

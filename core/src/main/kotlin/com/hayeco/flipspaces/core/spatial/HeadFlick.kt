package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs

/**
 * Fork: a head flick turns the window carousel ([WindowCarousel]). A flick is a quick turn of the head left or right
 * and back: an out swing at [START_DEG_S] or faster, lasting [OUT_MIN_MS] to [OUT_MAX_MS] and turning [MIN_DEG] to
 * [MAX_DEG], then a turn back of at least [BACK_SHARE] of it within [BACK_WITHIN_MS]. It counts the moment the head is
 * that far back, so the window slides in as the eyes come back to the middle. After one, nothing counts for [REST_MS],
 * so the rest of the way back is not read as a flick the other way.
 *
 * Looking round at an ordinary speed never starts a swing, and a long fast turn (looking at something well to the
 * side) is too long or too far, so neither turns the carousel. Fed the head's yaw (degrees, right positive) once a frame.
 */
class HeadFlick {
    /** The turn speed a swing needs, degrees a second. */
    var startDegS: Float = START_DEG_S

    private enum class State { IDLE, OUT, BACK, TOO_LONG }

    private var state = State.IDLE
    private var lastMs = -1L
    private var lastYaw = 0f
    private var sign = 0
    private var outStartMs = 0L
    private var outAngle = 0f
    private var outEndMs = 0L
    private var backAngle = 0f
    private var restUntilMs = Long.MIN_VALUE

    fun reset() {
        state = State.IDLE
        lastMs = -1L
    }

    /** The head's yaw [yawDeg] at [tMs]. Returns -1 for a flick to the left, +1 to the right, else 0. */
    fun feed(tMs: Long, yawDeg: Float): Int {
        if (!yawDeg.isFinite()) {
            reset()
            return 0
        }
        val dtMs = tMs - lastMs
        if (lastMs < 0L || dtMs <= 0L || dtMs > MAX_GAP_MS) {
            lastMs = tMs
            lastYaw = yawDeg
            state = State.IDLE
            return 0
        }
        val d = wrapDegrees(yawDeg - lastYaw)
        lastMs = tMs
        lastYaw = yawDeg
        val rate = d * 1000f / dtMs
        if (tMs < restUntilMs) {
            state = State.IDLE
            return 0
        }
        when (state) {
            State.IDLE -> if (abs(rate) >= startDegS) {
                state = State.OUT
                sign = if (rate > 0f) 1 else -1
                outStartMs = tMs - dtMs
                outAngle = abs(d)
            }
            State.OUT -> {
                val along = d * sign
                if (along * 1000f / dtMs >= startDegS * END_SHARE) {
                    outAngle += along
                    if (tMs - outStartMs > OUT_MAX_MS || outAngle > MAX_DEG) state = State.TOO_LONG
                } else if (tMs - outStartMs < OUT_MIN_MS || outAngle < MIN_DEG) {
                    state = State.IDLE
                } else {
                    state = State.BACK
                    outEndMs = tMs
                    backAngle = (-along).coerceAtLeast(0f)
                    if (backAngle >= outAngle * BACK_SHARE) return fire(tMs)
                }
            }
            State.BACK -> {
                backAngle += -d * sign
                if (backAngle >= outAngle * BACK_SHARE) return fire(tMs)
                if (tMs - outEndMs > BACK_WITHIN_MS) state = State.IDLE
            }
            State.TOO_LONG -> if (abs(rate) < startDegS * END_SHARE) state = State.IDLE
        }
        return 0
    }

    private fun fire(tMs: Long): Int {
        state = State.IDLE
        restUntilMs = tMs + REST_MS
        return sign
    }

    companion object {
        const val START_DEG_S = 150f
        /** A swing has ended once it is under this share of [START_DEG_S]. */
        const val END_SHARE = 0.35f
        const val OUT_MIN_MS = 30L
        const val OUT_MAX_MS = 350L
        const val MIN_DEG = 6f
        const val MAX_DEG = 50f
        const val BACK_SHARE = 0.5f
        const val BACK_WITHIN_MS = 500L
        const val REST_MS = 450L
        /** Frames further apart than this start again (a stall, tracking lost). */
        const val MAX_GAP_MS = 100L
    }
}

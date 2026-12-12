package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.ShizukuStatus

/**
 * Unreleased (stage 1 of the built-in shell helper, Dec 2026): where Pocket XR gets the shell user (uid 2000) from.
 * [SHIZUKU] is the Shizuku app, as before. [BUILT_IN] is Pocket XR's own helper, started over Wireless debugging after
 * the user pairs Pocket XR once (app platform/helper). Shizuku stays the default in this build.
 */
enum class ShellBackend {
    SHIZUKU,
    BUILT_IN,
    ;

    companion object {
        /** The stored name, or [SHIZUKU] for none or an unknown one. */
        fun parse(name: String?): ShellBackend = entries.firstOrNull { it.name == name } ?: SHIZUKU
    }
}

/** Where the built-in helper stands, for the setup screen and the logs. */
enum class HelperStatus {
    /** No ADB key paired with this phone's Wireless debugging yet. */
    NOT_PAIRED,

    /** Paired, but no helper is running (after a restart, or it was stopped). */
    STOPPED,

    /** Pocket XR is connecting over Wireless debugging and starting the helper. */
    STARTING,

    /** The helper answered and is from this version of Pocket XR. */
    RUNNING,
    ;

    /**
     * The same four answers the rest of the app already reads from Shizuku, so nothing else changes in stage 1.
     * Not paired reads as "not installed" and stopped as "not running" (their wording still names Shizuku; the tour
     * and banners are reworded in stage 2).
     */
    fun toShizukuStatus(): ShizukuStatus = when (this) {
        NOT_PAIRED -> ShizukuStatus.NOT_INSTALLED
        STOPPED, STARTING -> ShizukuStatus.NOT_RUNNING
        RUNNING -> ShizukuStatus.READY
    }

    companion object {
        /**
         * [paired]: a key was paired. [alive]: the helper's binder answers. [sameVersion]: it was started from this
         * Pocket XR version (an older one's calls may not match). [starting]: a start is under way.
         */
        fun of(paired: Boolean, alive: Boolean, sameVersion: Boolean, starting: Boolean): HelperStatus = when {
            alive && sameVersion -> RUNNING
            starting -> STARTING
            !paired && !alive -> NOT_PAIRED
            else -> STOPPED
        }
    }
}

/** The 6-digit code Android shows under "Pair device with pairing code". */
object PairingCode {
    const val LENGTH = 6

    /** The code from what the user typed (spaces and dashes allowed), or null when it is not 6 digits. */
    fun parse(input: String?): String? {
        if (input == null) return null
        val code = input.filterNot { it.isWhitespace() || it == '-' }
        return code.takeIf { it.length == LENGTH && it.all { c -> c in '0'..'9' } }
    }
}

/** Only Pocket XR itself (and the helper's own process) may call the helper's binders. */
object HelperCallers {
    fun allowed(callingUid: Int, appUid: Int, ownUid: Int): Boolean = callingUid == appUid || callingUid == ownUid
}

package com.hayeco.flipspaces.core.shell

/**
 * The one shell command Pocket XR runs over Wireless debugging: it starts the helper with app_process from Pocket XR's
 * own APK (as EthernetShell and HeadStreamShell already run), in a session of its own (setsid, or nohup where there is
 * no setsid) so it lives on when the ADB connection closes. Its output goes to [LOG_FILE], which the shell can write
 * and Pocket XR reads back over ADB when the helper does not answer. The command prints [MARKER] and the helper's pid.
 */
object HelperLaunch {
    const val MARKER = "POCKETXR_HELPER_STARTED"
    const val LOG_FILE = "/data/local/tmp/pocketxr-helper.log"

    /** The helper's process name (--nice-name; at most 15 characters, the kernel's limit for a process name). */
    const val PROCESS_NAME = "pocketxr_helper"

    /** Stops a helper an earlier start left running, by its process name. */
    fun stopCommand(): String = "pkill $PROCESS_NAME >/dev/null 2>&1; echo stopped"

    fun command(apkPath: String, mainClass: String, packageName: String, appUid: Int, versionCode: Int): String {
        val run = listOf(
            "app_process",
            "-Djava.class.path=${quote(apkPath)}",
            "/system/bin",
            "--nice-name=$PROCESS_NAME",
            quote(mainClass),
            quote(packageName),
            appUid.toString(),
            versionCode.toString(),
        ).joinToString(" ")
        val io = "</dev/null >${LOG_FILE} 2>&1"
        return "pkill $PROCESS_NAME >/dev/null 2>&1; " +
            "if command -v setsid >/dev/null 2>&1; then setsid $run $io & else nohup $run $io & fi; " +
            "echo $MARKER \$!"
    }

    /** The pid the command printed, or null when it did not print the marker (the shell refused, or no output). */
    fun startedPid(output: String): Int? = output.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith(MARKER) }
        ?.removePrefix(MARKER)
        ?.trim()
        ?.toIntOrNull()

    /** Single quotes for sh: everything literal, a ' inside closed, escaped and reopened. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}

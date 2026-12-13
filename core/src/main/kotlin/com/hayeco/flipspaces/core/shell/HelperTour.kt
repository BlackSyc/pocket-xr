package com.hayeco.flipspaces.core.shell

/**
 * Unreleased (built-in helper, stage 2): the tour's setup step for Pocket XR's own helper, in place of "install
 * Shizuku". Four steps, each ticked as far as the phone lets Pocket XR see it, and the one to do now lit.
 *
 * Developer options and Wireless debugging are read from Android's global settings. Some phones do not let an app read
 * Wireless debugging's, so either can be unknown (null): an unknown step is never ticked, and it is passed over when a
 * later step is already done (a paired phone has had both on), so the lit step is never one Pocket XR cannot judge.
 */
object HelperTour {
    enum class Step { DEVELOPER_OPTIONS, WIRELESS_DEBUGGING, PAIR, START }

    /** What the phone says now. [developerOptions] and [wirelessDebugging] are null when they could not be read. */
    data class Facts(
        val developerOptions: Boolean?,
        val wirelessDebugging: Boolean?,
        val status: HelperStatus,
    )

    enum class Mark { DONE, TO_DO, UNKNOWN }

    fun mark(step: Step, facts: Facts): Mark {
        // A running helper needed every step, whatever the settings say now (Wireless debugging may be off again).
        if (facts.status == HelperStatus.RUNNING) return Mark.DONE
        val paired = facts.status != HelperStatus.NOT_PAIRED
        return when (step) {
            Step.DEVELOPER_OPTIONS -> when (facts.developerOptions) {
                true -> Mark.DONE
                false -> Mark.TO_DO
                // Pairing needed Developer options, and turning them off again is rare.
                null -> if (paired) Mark.DONE else Mark.UNKNOWN
            }
            // Not implied by pairing: Wireless debugging often turns itself off after a restart or on another Wi-Fi.
            Step.WIRELESS_DEBUGGING -> when (facts.wirelessDebugging) {
                true -> if (facts.developerOptions == false) Mark.TO_DO else Mark.DONE
                false -> Mark.TO_DO
                null -> Mark.UNKNOWN
            }
            Step.PAIR -> if (paired) Mark.DONE else Mark.TO_DO
            Step.START -> Mark.TO_DO
        }
    }

    fun done(step: Step, facts: Facts): Boolean = mark(step, facts) == Mark.DONE

    /**
     * The step to do now: the first one known to be undone, or unknown with nothing after it done. Null once the
     * helper runs.
     */
    fun current(facts: Facts): Step? {
        if (facts.status == HelperStatus.RUNNING) return null
        val marks = Step.entries.map { mark(it, facts) }
        return Step.entries.firstOrNull { step ->
            when (marks[step.ordinal]) {
                Mark.DONE -> false
                Mark.TO_DO -> true
                Mark.UNKNOWN -> marks.drop(step.ordinal + 1).none { it == Mark.DONE }
            }
        }
    }

    /** The tour's row is ticked only when the helper runs. */
    fun ready(facts: Facts): Boolean = facts.status == HelperStatus.RUNNING

    /** Start is offered only when there is something to start: paired and not already starting. */
    fun canStart(facts: Facts): Boolean = facts.status == HelperStatus.STOPPED

    /** What the tour's buttons ask for. The last two switch between the helper and Shizuku. */
    enum class Action { OPEN_ABOUT_PHONE, OPEN_DEVELOPER_OPTIONS, OPEN_WIRELESS_DEBUGGING, PAIR, START, USE_SHIZUKU, USE_HELPER }

    /**
     * The button under [step], or null for none: a done step has none, and Start only when [canStart]. With Developer
     * options read as off, About phone (where Build number is), as Developer options does not open until they are on.
     */
    fun action(step: Step, facts: Facts): Action? {
        if (done(step, facts)) return null
        return when (step) {
            Step.DEVELOPER_OPTIONS -> if (facts.developerOptions == false) Action.OPEN_ABOUT_PHONE else Action.OPEN_DEVELOPER_OPTIONS
            Step.WIRELESS_DEBUGGING -> Action.OPEN_WIRELESS_DEBUGGING
            Step.PAIR -> Action.PAIR
            Step.START -> if (canStart(facts)) Action.START else null
        }
    }
}

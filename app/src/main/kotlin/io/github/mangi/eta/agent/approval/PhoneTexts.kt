package io.github.mangi.eta.agent.approval

import androidx.annotation.StringRes
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.phone.PhoneStepOutcome
import io.github.mangi.eta.agent.phone.PhoneTaskEnd

/** 手机动作、步骤结果与任务结束原因对应的界面文字。 */
internal object PhoneTexts {
    @StringRes
    fun kindLabel(kind: PhoneActionKind): Int = when (kind) {
        PhoneActionKind.OBSERVE -> R.string.maple_phone_kind_observe
        PhoneActionKind.OPEN_APP -> R.string.maple_phone_kind_open_app
        PhoneActionKind.TAP -> R.string.maple_phone_kind_tap
        PhoneActionKind.SCROLL -> R.string.maple_phone_kind_scroll
        PhoneActionKind.INPUT -> R.string.maple_phone_kind_input
        PhoneActionKind.KEY -> R.string.maple_phone_kind_key
        PhoneActionKind.SYSTEM_PANEL -> R.string.maple_phone_kind_system_panel
        PhoneActionKind.WAIT -> R.string.maple_phone_kind_wait
    }

    @StringRes
    fun outcomeLabel(outcome: PhoneStepOutcome): Int = when (outcome) {
        PhoneStepOutcome.DONE -> R.string.maple_phone_outcome_done
        PhoneStepOutcome.FAILED -> R.string.maple_phone_outcome_failed
        PhoneStepOutcome.DECLINED -> R.string.maple_phone_outcome_declined
        PhoneStepOutcome.TIMED_OUT -> R.string.maple_phone_outcome_timed_out
        PhoneStepOutcome.HANDED_BACK -> R.string.maple_phone_outcome_handed_back
        PhoneStepOutcome.USER_HANDLED -> R.string.maple_phone_outcome_user_handled
    }

    @StringRes
    fun endLabel(end: PhoneTaskEnd): Int = when (end) {
        PhoneTaskEnd.FINISHED -> R.string.maple_phone_end_finished
        PhoneTaskEnd.FAILED -> R.string.maple_phone_end_failed
        PhoneTaskEnd.USER_STOPPED -> R.string.maple_phone_end_user_stopped
        PhoneTaskEnd.INACTIVE -> R.string.maple_phone_end_inactive
        PhoneTaskEnd.SCREEN_OFF -> R.string.maple_phone_end_screen_off
        PhoneTaskEnd.LOCKED -> R.string.maple_phone_end_locked
        PhoneTaskEnd.HANDBACK_TIMEOUT -> R.string.maple_phone_end_handback_timeout
    }
}

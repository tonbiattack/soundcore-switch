package com.tonbiattack.soundcoreswitch.presentation

import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchSkipReason

/**
 * 自動切り替えの表示状態。
 *
 * 「なぜ切り替えていないのか」が分からないと、利用者は設定が壊れたと
 * 誤解する。待機中でも理由を保持して画面に出す。
 */
sealed interface AutoSwitchStatus {
    /** 自動切り替えが無効。 */
    data object Inactive : AutoSwitchStatus

    /** 有効で、いま切り替える必要が無い。 */
    data object Idle : AutoSwitchStatus

    /** 有効だが、条件を満たさないため待っている。 */
    data class Waiting(val reason: AutoSwitchSkipReason) : AutoSwitchStatus

    /** 一時停止中。 */
    data object Paused : AutoSwitchStatus

    /** 自動で切り替えた。 */
    data class Switched(val targetName: String) : AutoSwitchStatus

    /** 自動切り替えを試みて失敗した。 */
    data class Failed(val reason: FailureReason) : AutoSwitchStatus
}

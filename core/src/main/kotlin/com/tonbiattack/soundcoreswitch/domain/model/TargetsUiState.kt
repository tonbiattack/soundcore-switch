package com.tonbiattack.soundcoreswitch.domain.model

/**
 * 接続先一覧の表示状態。
 *
 * 「まだ読んでいない」「読込中」「取得できた」「取得できなかった」を区別する。
 * 取得できなかったときに空リストを出して「接続先が無い」と誤認させてはならない。
 *
 * 保存した一覧は無いため、[Ready] は**直前に実機から取得できた一覧**だけを表す。
 * 取得中・取得失敗中に古い一覧を [Ready] として残してはならない（Issue #45）。
 */
sealed interface TargetsUiState {
    /** まだ取得していない、または取得中。 */
    data object Loading : TargetsUiState

    /** 実機から取得できた最新の一覧。[snapshot] は取得した時点の状態。 */
    data class Ready(val snapshot: TargetSnapshot) : TargetsUiState

    /** 取得できなかった。理由を表示し、再試行できるようにする。 */
    data class Unavailable(val reason: FailureReason) : TargetsUiState
}

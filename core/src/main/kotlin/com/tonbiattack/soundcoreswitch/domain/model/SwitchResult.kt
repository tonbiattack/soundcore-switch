package com.tonbiattack.soundcoreswitch.domain.model

/**
 * 切り替え要求の結果。
 *
 * 重要: [Confirmed] は「状態を再取得して、対象が接続中になったことを確認できた」場合のみ返す。
 * 要求を送れただけでは成功ではない（仕様書 F-04 / Issue #4「失敗を成功として扱わない」）。
 */
sealed interface SwitchResult {
    /**
     * 切り替えを確認できた。
     *
     * @param target 接続中になったことを確認した接続先。
     * @param elapsedMillis 要求から確認までの所要時間（ミリ秒）。表示と調査に使う。
     */
    data class Confirmed(
        val target: MultipointTarget,
        val elapsedMillis: Long = 0,
    ) : SwitchResult

    /** 切り替えを確認できなかった。理由を保持する。 */
    data class Failed(val reason: FailureReason) : SwitchResult
}

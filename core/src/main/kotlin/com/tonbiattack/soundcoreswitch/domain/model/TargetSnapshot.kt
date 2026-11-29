package com.tonbiattack.soundcoreswitch.domain.model

/**
 * 接続先一覧のスナップショット。
 *
 * キャッシュは廃止したため、この型は「直前に実機から取得した一覧」だけを表す。
 * [observedAt] はその取得時刻で、画面の「最終更新」表示にだけ使う。
 * 保存はしない（プロセスを終えたら失われる）。
 *
 * @property observedAt この情報を実機から取得した時刻（epoch millis）。
 */
data class TargetSnapshot(
    val targets: List<MultipointTarget>,
    val observedAt: Long,
)

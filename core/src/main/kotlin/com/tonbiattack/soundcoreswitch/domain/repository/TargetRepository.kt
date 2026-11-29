package com.tonbiattack.soundcoreswitch.domain.repository

import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult

/**
 * 接続先一覧の取得口。
 *
 * **実機（イヤホン）から取得するだけの口であり、永続キャッシュは持たない。**
 * 接続先一覧と接続状態はイヤホン側で刻々と変わり、外部端末からの操作でも変わる。
 * 保存した一覧を「現在の状態」として表示すると、実際とずれたまま誤操作させる。
 * 取得にかかる時間は約1秒（docs/MEASUREMENT.md）であり、正確性を優先する。
 *
 * 上位層（ViewModel）はこのインターフェースだけに依存し、機種差分を知らない。
 */
interface TargetRepository {
    /**
     * 機種アダプタから最新の接続先一覧を取得する。
     *
     * 失敗を空リストで表してはならない（「接続先が無い」と誤認させる）。
     * [TargetListResult.Unavailable] で理由を返す。
     */
    suspend fun fetch(device: EarbudsDevice): TargetListResult
}

package com.tonbiattack.soundcoreswitch.platform

import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapterRegistry
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.repository.TargetRepository
import kotlinx.coroutines.CancellationException

/**
 * 機種アダプタから接続先一覧を取得する [TargetRepository] の実装。
 *
 * 上位層（ViewModel）はこのクラスだけに依存し、機種差分を知らない（仕様書 §8）。
 *
 * 方針:
 * - **キャッシュは持たない。** 呼ばれるたびに機種アダプタへ問い合わせる（Issue #45）。
 * - 機種アダプタが無ければ [FailureReason.UnsupportedModel] を返す。
 *   未対応機種で通信を試みない。
 * - アダプタが例外を投げても落とさず [FailureReason.Unknown] に変換する。
 *
 * @param registry 機種 ID からアダプタを引くレジストリ。
 */
class DefaultTargetRepository(
    private val registry: MultipointAdapterRegistry,
) : TargetRepository {

    override suspend fun fetch(device: EarbudsDevice): TargetListResult {
        val adapter = registry.adapterFor(device.model.id)
            ?: return TargetListResult.Unavailable(FailureReason.UnsupportedModel)

        return try {
            adapter.readTargets(device)
        } catch (e: CancellationException) {
            // コルーチンのキャンセルは失敗理由に変換せず、そのまま伝播させる。
            throw e
        } catch (e: Exception) {
            TargetListResult.Unavailable(FailureReason.Unknown)
        }
    }
}

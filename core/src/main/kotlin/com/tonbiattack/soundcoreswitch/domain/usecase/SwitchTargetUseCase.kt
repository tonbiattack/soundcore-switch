package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailabilityChecker
import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapterRegistry
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import kotlinx.coroutines.CancellationException

/**
 * 接続先の切り替えを実行し、結果を確定する。
 *
 * 処理の流れ:
 * 1. 前提条件を確認する（機種対応・Bluetooth・イヤホン接続）。
 * 2. 機種アダプタへ切り替え要求を送る。
 * 3. **状態を再取得して**、対象が接続中になったことを再確認する。
 *    再取得できなかった場合は、アダプタの確認結果（維持まで確認済み）を採用する。
 * 4. 確認できた場合のみ [SwitchResult.Confirmed] を返す。
 *
 * 3 を独立して行うのは、アダプタの応答だけを信用しないためである。
 * 要求を送れたことと切り替えが成立したことは別であり、後者だけを成功として扱う
 * （仕様書 F-04、Issue #4「失敗を成功として扱わない」）。
 */
class SwitchTargetUseCase(
    private val registry: MultipointAdapterRegistry,
    private val bluetooth: BluetoothAvailabilityChecker,
) {
    suspend fun execute(
        device: EarbudsDevice,
        target: MultipointTarget,
        disconnectCandidateId: String? = null,
    ): SwitchResult = try {
        executeChecked(device, target, disconnectCandidateId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // 切り替えの途中で Bluetooth が切れた場合など、前提確認・アダプタの
        // 外側で例外が起きることがある。未捕捉のままにすると呼び出し元の
        // コルーチンが落ち、画面ごと終了する（Android は未捕捉例外でプロセス終了）。
        // 失敗として返し、UI は失敗表示に変わるようにする。
        SwitchResult.Failed(FailureReason.Unknown)
    }

    private suspend fun executeChecked(
        device: EarbudsDevice,
        target: MultipointTarget,
        disconnectCandidateId: String?,
    ): SwitchResult {
        // 1. 前提条件。未対応機種では決して要求を送らない。
        if (!device.supportLevel.allowsSwitching) {
            return SwitchResult.Failed(FailureReason.UnsupportedModel)
        }
        when (bluetooth.check()) {
            BluetoothAvailability.Ready -> Unit
            BluetoothAvailability.Off -> return SwitchResult.Failed(FailureReason.BluetoothOff)
            BluetoothAvailability.PermissionDenied ->
                return SwitchResult.Failed(FailureReason.PermissionDenied)
            BluetoothAvailability.NotSupported ->
                return SwitchResult.Failed(FailureReason.UnsupportedModel)
            is BluetoothAvailability.Unknown ->
                return SwitchResult.Failed(FailureReason.Unknown)
        }
        // 接続状態が「切断中」と確定している場合だけ止める。
        // 「不明」は取得できなかっただけで、切断とは限らない（仕様書 F-02）。
        // 端末によってはプロファイル API が使えず常に不明になるため、
        // 不明を理由に操作を塞ぐと、実際には接続中でも何もできなくなる。
        // 到達できない場合はアダプタ側の通信が失敗し、具体的な理由で返る。
        if (device.connection == ConnectionStatus.DISCONNECTED) {
            return SwitchResult.Failed(FailureReason.EarbudsNotConnected)
        }

        val adapter = registry.adapterFor(device.model.id)
            ?: return SwitchResult.Failed(FailureReason.UnsupportedModel)

        // 2. 切り替え要求。アダプタ自身も確認するが、ここでは結果を鵜呑みにしない。
        
        when (val sent = adapter.switchTo(device, target, disconnectCandidateId)) {
            is SwitchResult.Failed -> return sent
            is SwitchResult.Confirmed -> Unit
        }

        // 3. 状態を再取得して確定する。
        //
        // アダプタは既に一覧を再取得して接続中と維持を確認している。ここでの
        // 再取得は独立した裏付けとして残すが、**取得できなかったことを失敗にしない**。
        // 接続を使い回すと応答が混ざって一覧が不完全になることがあり（実機で確認）、
        // そこで失敗にすると、実際に切り替わっているのに「失敗」と表示してしまう。
        return when (val reread = adapter.readTargets(device)) {
            is TargetListResult.Unavailable -> SwitchResult.Confirmed(target)
            is TargetListResult.Available -> {
                val confirmed = reread.targets.firstOrNull { it.id == target.id }
                when {
                    confirmed == null -> SwitchResult.Failed(FailureReason.TargetNotFound)
                    confirmed.status == ConnectionStatus.CONNECTED ->
                        SwitchResult.Confirmed(confirmed)
                    // 再取得できたが接続中になっていない。成功として扱わない。
                    else -> SwitchResult.Failed(FailureReason.SwitchUnconfirmed)
                }
            }
        }
    }

    /**
     * 指定した接続先が、いまも接続中かを確認する。
     *
     * 切り替え成功後に「本当に維持されているか」を後から確かめるために使う。
     * イヤホンは接続先と確立できなくても、一覧上はいったん接続中と報告し、
     * しばらくして切断中へ戻すことがあるため、時間を置いた確認が必要になる。
     *
     * @return 接続中なら true、切断中なら false、判断できなければ null。
     */
    suspend fun isStillConnected(device: EarbudsDevice, target: MultipointTarget): Boolean? {
        val adapter = registry.adapterFor(device.model.id) ?: return null
        return try {
            when (val reread = adapter.readTargets(device)) {
                is TargetListResult.Unavailable -> null
                is TargetListResult.Available ->
                    reread.targets.firstOrNull { it.id == target.id }?.status ==
                        ConnectionStatus.CONNECTED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}


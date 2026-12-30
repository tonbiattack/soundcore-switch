package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailabilityChecker
import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapterRegistry
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import kotlinx.coroutines.CancellationException

/**
 * 指定した接続先を切断する。
 *
 * 純正アプリのように、接続先ごとに接続・切断を切り替えられるようにするために使う。
 * 切り替え（[SwitchTargetUseCase]）が「接続して状態を確認する」のに対し、
 * こちらは「切断して状態を確認する」。
 *
 * 要求を送れたことと切断が成立したことは別である。アダプタの確認に加えて、
 * ここでも一覧を取得し直して切断中になったことを確かめる（取得できなければ
 * アダプタの確認結果を採用する）。確認できなければ成功として扱わない。
 */
class DisconnectTargetUseCase(
    private val registry: MultipointAdapterRegistry,
    private val bluetooth: BluetoothAvailabilityChecker,
) {
    suspend fun execute(device: EarbudsDevice, targetId: String): SwitchResult = try {
        executeChecked(device, targetId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // 切り替えと同じく、前提確認やアダプタの外側で起きた例外で
        // 呼び出し元のコルーチン（ひいてはアプリ）を落とさない。
        SwitchResult.Failed(FailureReason.Unknown)
    }

    private suspend fun executeChecked(device: EarbudsDevice, targetId: String): SwitchResult {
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
        // 切断中のイヤホンには何も送れない。ただし「不明」は止めない。
        if (device.connection == ConnectionStatus.DISCONNECTED) {
            return SwitchResult.Failed(FailureReason.EarbudsNotConnected)
        }

        val adapter = registry.adapterFor(device.model.id)
            ?: return SwitchResult.Failed(FailureReason.UnsupportedModel)

        val sent = try {
            adapter.disconnect(device, targetId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return SwitchResult.Failed(FailureReason.Unknown)
        }
        if (sent is SwitchResult.Failed) return sent

        // 2. 独立した裏付け。取得できなかったことを失敗にはしない
        //    （自分の接続を切った直後は、そもそも一覧が取れない）。
        return when (val reread = adapter.readTargets(device)) {
            is TargetListResult.Unavailable -> sent
            is TargetListResult.Available -> {
                val confirmed = reread.targets.firstOrNull {
                    MacAddress.sameDevice(it.id, targetId)
                }
                when {
                    confirmed == null -> SwitchResult.Failed(FailureReason.TargetNotFound)
                    confirmed.status == ConnectionStatus.DISCONNECTED -> sent
                    else -> SwitchResult.Failed(FailureReason.DisconnectUnconfirmed)
                }
            }
        }
    }
}

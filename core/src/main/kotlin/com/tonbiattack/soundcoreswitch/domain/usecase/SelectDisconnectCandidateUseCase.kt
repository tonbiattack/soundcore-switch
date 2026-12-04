package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.model.DisconnectBlockReason
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.ProtectionSettings

/**
 * 接続上限に達したとき、どの接続先を切断するかを決める。
 *
 * **誤切断を避けることを最優先にする。** 切断してよいと確信できない場合は
 * 候補を返さず、理由を返す。切り替えできないことより、必要な端末を切ることのほうが
 * 損失が大きいため。
 *
 * 判定の原則:
 * - 同一性は MAC アドレス（[MultipointTarget.id]）で判定する。表示名は使わない。
 *   端末名は変更でき、同名の端末も存在し得るため。
 * - 保護された端末は決して候補にしない。
 * - 操作元の端末は候補にしない（切ると通信が途切れて切り替えが成立しない）。
 * - 操作元を特定できない場合は自動切断しない（試して切るのは安全装置にならない）。
 */
class SelectDisconnectCandidateUseCase {

    /**
     * 切断候補を優先順に返す。
     *
     * @param connected 現在接続中の接続先。
     * @param protection 保護設定。
     * @param thisDeviceId 操作元の端末 ID（MAC）。特定できなければ null。
     * @param thisDeviceName 操作元の端末名。[thisDeviceId] が null のときの代替。
     * @return 候補のリスト。空なら [blockReason] に理由が入る。
     */
    fun select(
        connected: List<MultipointTarget>,
        protection: ProtectionSettings,
        thisDeviceId: String?,
        thisDeviceName: String? = null,
    ): DisconnectSelection {
        if (connected.isEmpty()) {
            return DisconnectSelection(emptyList(), DisconnectBlockReason.NoConnectedTargets)
        }

        // 保護された端末を除く。ID（MAC）で判定する。
        val unprotected = connected.filter { protection.allowsDisconnect(it.id) }
        if (unprotected.isEmpty()) {
            return DisconnectSelection(
                emptyList(),
                DisconnectBlockReason.AllProtected(connected.map { it.displayName }),
            )
        }

        // 操作元を特定できているなら、それを除く。
        // 一覧の MAC は OS の値とバイト順が逆になっているため、並びの違いを吸収して比べる
        // （docs/RESEARCH.md §9.2）。
        if (thisDeviceId != null) {
            val others = unprotected.filter { !MacAddress.sameDevice(it.id, thisDeviceId) }
            if (others.isEmpty()) {
                return DisconnectSelection(emptyList(), DisconnectBlockReason.OnlyThisDevice)
            }
            return DisconnectSelection(others, null)
        }

        // MAC は取れないが名前は分かる場合、名前で照合する。
        // Android 10 以降はローカル MAC を取得できないため、これが実質的な手段になる。
        if (thisDeviceName != null) {
            val normalized = thisDeviceName.trim().lowercase()
            val others = unprotected.filter { it.displayName.trim().lowercase() != normalized }
            if (others.isEmpty()) {
                return DisconnectSelection(emptyList(), DisconnectBlockReason.OnlyThisDevice)
            }
            return DisconnectSelection(others, null)
        }

        // 操作元を特定できない。
        //
        // **切断はしない。** 以前は「保護対象以外を1台ずつ試し、切断後に通信が
        // 途切れたらそれが操作元だった」という方法を採っていたが、これは
        // **操作元を実際に切る**（切ってから初めて分かる）ため安全装置になっていない。
        //
        // 2026-12-03、Windows 11 + MediaTek アダプタの環境でレジストリから
        // ローカルアドレスを取得できず、切り替えの再試行時に**この PC 自身の
        // 接続が切れる**不具合が発生した。誤切断より「切り替えできない」ほうが
        // 損失が小さいため、特定できない場合は中止する。
        return DisconnectSelection(
            emptyList(),
            DisconnectBlockReason.CannotIdentifyThisDevice,
        )
    }
}

/**
 * 切断候補の選択結果。
 *
 * @property candidates 切断を試みる順の候補。空なら [blockReason] が入る。
 * @property blockReason 候補を選べなかった理由。候補がある場合は null。
 */
data class DisconnectSelection(
    val candidates: List<MultipointTarget>,
    val blockReason: DisconnectBlockReason?,
) {
    /** 切断を試みられるか。 */
    val hasCandidates: Boolean
        get() = candidates.isNotEmpty()
}

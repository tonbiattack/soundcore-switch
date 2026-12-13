package com.tonbiattack.soundcoreswitch.testing

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailabilityChecker
import com.tonbiattack.soundcoreswitch.domain.adapter.EarbudsScanner
import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapter
import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapterRegistry
import com.tonbiattack.soundcoreswitch.domain.adapter.ScanResult
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsModel
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.AutoSwitchSettings
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.ProtectionSettings
import com.tonbiattack.soundcoreswitch.domain.model.SwitchPreset
import com.tonbiattack.soundcoreswitch.domain.model.SupportLevel
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.repository.SettingsRepository
import com.tonbiattack.soundcoreswitch.domain.repository.TargetRepository

/**
 * テスト用のフェイク実装。
 *
 * ドメイン層は Android フレームワークに依存しないため、モックライブラリ無しで
 * 手書きのフェイクだけでテストできる。ここに集約して各テストから再利用する。
 */

/** 固定の Bluetooth 状態を返す。 */
class FakeBluetoothChecker(
    var availability: BluetoothAvailability = BluetoothAvailability.Ready,
) : BluetoothAvailabilityChecker {
    override fun check(): BluetoothAvailability = availability
}

/** 固定の検出結果を返す。 */
class FakeScanner(
    var result: ScanResult = ScanResult.Found(emptyList()),
) : EarbudsScanner {
    var scanCount: Int = 0
        private set

    override suspend fun scan(): ScanResult {
        scanCount++
        return result
    }
}

/**
 * 呼び出しを記録するアダプタ。
 *
 * [switchResult] と [targetsAfterSwitch] を差し替えることで、
 * 「要求は成功したが状態が変わっていない」ケースを再現できる。
 */
class FakeMultipointAdapter(
    override val modelId: String,
    var targets: TargetListResult = TargetListResult.Available(emptyList()),
    var switchResult: SwitchResult = SwitchResult.Confirmed(
        MultipointTarget(id = "t1", displayName = "PC"),
    ),
    var targetsAfterSwitch: TargetListResult? = null,
    var throwOnSwitch: Boolean = false,
    /** [disconnect] の戻り値。切断の確認結果を差し替える。 */
    var disconnectResult: SwitchResult = SwitchResult.Confirmed(
        MultipointTarget(id = "t1", displayName = "PC"),
    ),
    /** 切断後に再取得したときの一覧。null なら [targets] を使う。 */
    var targetsAfterDisconnect: TargetListResult? = null,
    /**
     * 保護設定の供給元。
     *
     * 実装（SoundcoreMultipointAdapter）と同じく、切断候補を選ぶ時点で
     * 同期的に参照する。ViewModel の変更がここに伝わることを検証できる。
     */
    private val protectionProvider: () -> ProtectionSettings = { ProtectionSettings() },
) : MultipointAdapter {
    var switchCalls: Int = 0
        private set
    var readCalls: Int = 0
        private set

    /** 現在の保護設定。テストから検証するために公開する。 */
    fun protectedTargetIds(): Set<String> = protectionProvider().protectedTargetIds

    override suspend fun readTargets(device: EarbudsDevice): TargetListResult {
        readCalls++
        // 切り替え後・切断後の再取得では、指定があればそちらを返す。
        if (disconnectCalls > 0) {
            targetsAfterDisconnect?.let { return it }
        }
        val after = targetsAfterSwitch
        if (switchCalls > 0 && after != null) return after
        return targets
    }

    var lastDisconnectCandidateId: String? = null

    var disconnectCalls: Int = 0
        private set

    override suspend fun switchTo(
        device: EarbudsDevice,
        target: MultipointTarget,
        disconnectCandidateId: String?,
    ): SwitchResult {
        switchCalls++
        lastDisconnectCandidateId = disconnectCandidateId
        if (throwOnSwitch) error("boom")
        return switchResult
    }

    override suspend fun disconnect(
        device: EarbudsDevice,
        targetId: String,
    ): SwitchResult {
        disconnectCalls++
        lastDisconnectTargetId = targetId
        return disconnectResult
    }

    var lastDisconnectTargetId: String? = null
}

/** 機種 ID でアダプタを引く。未登録なら null。 */
class FakeRegistry(
    private val adapters: Map<String, MultipointAdapter> = emptyMap(),
) : MultipointAdapterRegistry {
    override fun adapterFor(modelId: String): MultipointAdapter? = adapters[modelId]
}

/** メモリ上の設定。 */
class InMemorySettings(
    private var address: String? = null,
    private var favorites: Set<String> = emptySet(),
    private var protection: ProtectionSettings = ProtectionSettings(),
    private var priority: ConnectionPriority = ConnectionPriority(),
    private var autoSwitch: AutoSwitchSettings = AutoSwitchSettings(),
    private var presets: List<SwitchPreset> = emptyList(),
) : SettingsRepository {
    override suspend fun lastSelectedAddress(): String? = address

    override suspend fun setLastSelectedAddress(address: String) {
        this.address = address
    }

    override suspend fun favoriteTargetIds(): Set<String> = favorites

    override suspend fun setFavorite(targetId: String, favorite: Boolean) {
        favorites = if (favorite) favorites + targetId else favorites - targetId
    }

    override suspend fun protectionSettings(): ProtectionSettings = protection

    override suspend fun setProtectionSettings(settings: ProtectionSettings) {
        protection = settings
    }

    override suspend fun connectionPriority(): ConnectionPriority = priority

    override suspend fun setConnectionPriority(priority: ConnectionPriority) {
        this.priority = priority
    }

    override suspend fun autoSwitchSettings(): AutoSwitchSettings = autoSwitch

    override suspend fun setAutoSwitchSettings(settings: AutoSwitchSettings) {
        autoSwitch = settings
    }

    override suspend fun switchPresets(): List<SwitchPreset> = presets

    override suspend fun setSwitchPresets(presets: List<SwitchPreset>) {
        this.presets = presets
    }
}

/**
 * 機種アダプタから接続先一覧を取得するリポジトリ。
 *
 * 本番実装（`DefaultTargetRepository`）と同じく、**キャッシュを持たない**。
 * テストでは [fetchResult] を差し替えて失敗経路を作る。
 *
 * @property onFetch 取得のたびに呼ばれるフック。実機側の状態変化を模すのに使う。
 */
class FakeTargetRepository(
    var fetchResult: TargetListResult = TargetListResult.Available(emptyList()),
    private val onFetch: (() -> Unit)? = null,
) : TargetRepository {
    var fetchCount: Int = 0
        private set

    override suspend fun fetch(device: EarbudsDevice): TargetListResult {
        fetchCount++
        onFetch?.invoke()
        return fetchResult
    }
}

/** テスト用のイヤホンを作る。 */
fun earbuds(
    address: String = "AA:BB:CC:DD:EE:FF",
    displayName: String = "Space A40",
    modelId: String = "space-a40",
    supportLevel: SupportLevel = SupportLevel.SUPPORTED,
    connection: ConnectionStatus = ConnectionStatus.CONNECTED,
): EarbudsDevice = EarbudsDevice(
    address = address,
    displayName = displayName,
    model = EarbudsModel(id = modelId, displayName = displayName),
    supportLevel = supportLevel,
    connection = connection,
)

/** テスト用の接続先を作る。 */
fun target(
    id: String = "t1",
    displayName: String = "Windows PC",
    status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    isThisDevice: Boolean = false,
): MultipointTarget = MultipointTarget(
    id = id,
    displayName = displayName,
    status = status,
    isThisDevice = isThisDevice,
)





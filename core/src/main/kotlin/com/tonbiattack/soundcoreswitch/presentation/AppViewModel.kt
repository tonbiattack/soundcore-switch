package com.tonbiattack.soundcoreswitch.presentation

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailabilityChecker
import com.tonbiattack.soundcoreswitch.domain.adapter.EarbudsScanner
import com.tonbiattack.soundcoreswitch.domain.adapter.ScanResult
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivityMonitor
import com.tonbiattack.soundcoreswitch.domain.model.AutoSwitchSettings
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.Hotkey
import com.tonbiattack.soundcoreswitch.domain.model.SwitchPreset
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.ProtectionSettings
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.SwitchUiState
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetSnapshot
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.domain.repository.ProtectionCache
import com.tonbiattack.soundcoreswitch.domain.repository.SettingsRepository
import com.tonbiattack.soundcoreswitch.domain.repository.TargetRepository
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchDecision
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchInput
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchRuntime
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchSkipReason
import com.tonbiattack.soundcoreswitch.domain.usecase.DisconnectTargetUseCase
import com.tonbiattack.soundcoreswitch.domain.usecase.OrderTargetsUseCase
import com.tonbiattack.soundcoreswitch.domain.usecase.PlanAutoSwitchUseCase
import com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * 画面の状態を組み立てる。
 *
 * 設計方針:
 * - **接続先一覧と接続状態は保存しない。** 起動時・イヤホン変更時・画面復帰時・
 *   手動更新時に、必ず実機から取得する（Issue #45）。イヤホン側の状態は
 *   外部端末からの操作でも変わるため、保存した一覧を「現在の状態」として
 *   表示すると、実際とずれたまま誤操作させる。
 * - 取得中は [TargetsUiState.Loading]、失敗時は [TargetsUiState.Unavailable] にして
 *   理由と再試行を出す。古い一覧を残して押せる状態にしない。
 * - 切り替えは [SwitchTargetUseCase] に委譲し、成功の確定はそこで行う。
 *   さらに**送る前にも一覧を取り直し**、対象がいまも存在するか確かめる。
 * - 送信中は [AppUiState.canSwitch] が false になり、二重送信を防ぐ（仕様書 §5）。
 *
 * 選択の解決は必ず「イヤホン検出の後」に1か所で行う。検出と前回選択の復元を
 * 並行して走らせると、復元が空の一覧を見て失敗する競合が起きるため。
 *
 * 永続化するのは**ユーザー設定だけ**（お気に入り・保護・前回選択したイヤホン）。
 *
 * @param scope 画面のライフサイクルに紐づくスコープ。
 * @param now 現在時刻の供給元。テストで固定するために注入する。
 */
class AppViewModel(
    private val scanner: EarbudsScanner,
    private val targetRepository: TargetRepository,
    private val settings: SettingsRepository,
    private val switchTarget: SwitchTargetUseCase,
    private val bluetooth: BluetoothAvailabilityChecker,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * 保護設定のメモリキャッシュ。
     *
     * アダプタは切断候補を選ぶ時点で保護設定を**同期的に**参照する。
     * そのため、ここでの変更をキャッシュにも反映しないと、
     * 画面で保護してもアダプタには伝わらず保護が効かない。
     *
     * これは**ユーザー設定**のメモリ上の写しであり、接続先一覧のキャッシュではない。
     */
    private val protectionCache: ProtectionCache? = null,
    /**
     * 切り替え成功後に、接続が維持されているかを再確認するまでの時間。
     *
     * イヤホンは接続先の端末と確立できない場合でも、一覧上はいったん
     * 「接続中」と報告し、十数秒後に切断中へ戻すことがある（実機で確認）。
     * 切り替え直後だけを見て成功と表示すると、利用者からは
     * 「一瞬つながって、すぐ切れた」と見える。
     *
     * 少し待ってから再確認し、切れていれば理由を表示する。
     * 0 以下にすると再確認しない（テストや即応性を優先する場合）。
     */
    private val retentionWatchMillis: Long = 15_000,
    /** 自動切り替えの判定。純粋な関数なので既定値で動く。 */
    private val planAutoSwitch: PlanAutoSwitchUseCase = PlanAutoSwitchUseCase(),
    /**
     * 音声の再生・通話状態の取得元。
     *
     * 取得できないプラットフォームでは [AudioActivity.Unknown] を返す。
     * 不明なときに実行しないのが既定（安全側）。
     */
    private val audioActivity: AudioActivityMonitor = AudioActivityMonitor { AudioActivity.Unknown },
    /** 操作元（この端末）の Bluetooth アドレス。 */
    private val localDeviceId: () -> String? = { null },
    /** 操作元（この端末）の Bluetooth 名。MAC を取れない環境のフォールバック。 */
    private val localDeviceName: () -> String? = { null },
    /** 手動で切り替えたあと、自動切り替えを保留する時間。 */
    private val manualOverrideMillis: Long = 10 * 60_000,
    /** イヤホンが同時に接続できる台数。 */
    private val maxConnections: Int = 2,
    /**
     * プリセットが変わったときの通知。
     *
     * ホットキーの登録はプラットフォーム依存なので、ここでは通知だけ行う。
     * 登録に失敗したキーは [reportPresetIssues] で画面へ返す。
     */
    private val onPresetsChanged: ((List<SwitchPreset>) -> Unit)? = null,
    /**
     * 接続先の切断。純正アプリのように接続先ごとに接続・切断を切り替えるために使う。
     * 指定が無い場合は切断操作を「未対応」として扱う（テストの互換性のため）。
     */
    private val disconnectTarget: DisconnectTargetUseCase? = null,
) {
    private val _state = MutableStateFlow(AppUiState())
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null
    private var switchJob: Job? = null

    /** 切り替え後に接続の維持を確認するジョブ。 */
    private var retentionJob: Job? = null

    /** 自動切り替えの実行ジョブ。 */
    private var autoSwitchJob: Job? = null

    /** 自動切り替えの実行履歴（一時停止・手動優先・冷却・失敗回数）。 */
    private var autoSwitchRuntime = AutoSwitchRuntime()

    /** 設定を復元済みか。画面復帰のたびに復元し直さないためのフラグ。 */
    private var preferencesRestored = false

    /**
     * 接続先取得の世代番号。
     *
     * 取得を開始するたびに進める。応答が遅い取得が後から完了しても、
     * 世代が古ければ UI を書き換えない（古い状態で上書きさせない）。
     */
    private var targetsGeneration = 0L

    /** 接続先の並べ替え（お気に入りを先頭に出す）。 */
    private val orderTargets = OrderTargetsUseCase()

    /**
     * 画面表示時に呼ぶ。
     *
     * Bluetooth の状態を確認してから、検出と接続先の取得を非同期に開始する。
     * UI をブロックしない。
     *
     * **画面が前面に戻るたびに呼ばれる。** 設定の復元は初回だけ行い、
     * 2回目以降は状態の取り直しだけにする（毎回復元すると、
     * 画面で変更した内容が保存前の値に戻る恐れがある）。
     */
    fun start() {
        _state.update { it.copy(bluetooth = checkBluetooth()) }
        if (!preferencesRestored) {
            preferencesRestored = true
            scope.launch { restorePreferencesSafely() }
        }
        refresh()
    }

    /**
     * Bluetooth の状態確認を、例外で画面を落とさずに行う。
     *
     * 権限や Bluetooth の状態は端末側で随時変わるため、確認処理そのものが
     * 例外を投げる場合がある。その場合も「判定できなかった」として扱う。
     */
    private fun checkBluetooth(): BluetoothAvailability = runCatching { bluetooth.check() }
        .getOrElse { BluetoothAvailability.Unknown(FailureReason.Unknown) }

    /** 設定の復元は起動を止めない。想定外の例外もここで受け止める。 */
    private suspend fun restorePreferencesSafely() {
        try {
            restorePreferences()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 設定が読めなくても既定値で動作できる。画面は落とさない。
        }
    }

    /**
     * 保存済みの設定（お気に入り・保護）を復元する。
     *
     * 失敗しても起動を止めない。設定は無くても動作する。
     *
     * 保護設定は**アダプタが参照するキャッシュにも反映する**。
     * これを忘れると、再起動後に保護が効かなくなる。
     */
    private suspend fun restorePreferences() {
        val favorites = runCatching { settings.favoriteTargetIds() }.getOrDefault(emptySet())
        val protection = runCatching { settings.protectionSettings() }
            .getOrDefault(ProtectionSettings())
        val priority = runCatching { settings.connectionPriority() }
            .getOrDefault(ConnectionPriority())
        val autoSwitch = runCatching { settings.autoSwitchSettings() }
            .getOrDefault(AutoSwitchSettings())
        val presets = runCatching { settings.switchPresets() }.getOrDefault(emptyList())
        _state.update {
            it.copy(
                favoriteTargetIds = favorites,
                protectedTargetIds = protection.protectedTargetIds,
                priority = priority,
                autoSwitch = autoSwitch,
                presets = presets,
                autoSwitchStatus = if (autoSwitch.enabled) {
                    AutoSwitchStatus.Idle
                } else {
                    AutoSwitchStatus.Inactive
                },
            )
        }
        // アダプタが参照するキャッシュを復元した内容に合わせる。
        runCatching { protectionCache?.update(protection) }
        // ホットキーの登録はプラットフォーム側の仕事なので、復元した内容を通知する。
        // 登録に失敗しても画面の起動を止めない。
        runCatching { onPresetsChanged?.invoke(presets) }
    }

    /**
     * お気に入りを切り替える。
     *
     * 表示順に即座に反映し、保存は非同期に行う。
     */
    fun toggleFavorite(targetId: String) {
        val current = _state.value
        val next = if (targetId in current.favoriteTargetIds) {
            current.favoriteTargetIds - targetId
        } else {
            current.favoriteTargetIds + targetId
        }
        _state.update { it.copy(favoriteTargetIds = next) }
        scope.launch {
            runCatching { settings.setFavorite(targetId, targetId in next) }
        }
        // 並び順を反映するため、表示中の一覧を組み直す。
        reorderTargets()
    }

    /**
     * 保護（自動切断の禁止）を切り替える。
     *
     * 保護した端末は、接続上限に達しても自動で切断されない。
     *
     * **キャッシュにも同時に反映する。** アダプタは切断候補を選ぶ時点で
     * キャッシュを同期的に参照するため、保存だけでは保護が効かない。
     */
    fun toggleProtection(targetId: String) {
        val current = _state.value
        val next = if (targetId in current.protectedTargetIds) {
            current.protectedTargetIds - targetId
        } else {
            current.protectedTargetIds + targetId
        }
        _state.update { it.copy(protectedTargetIds = next) }

        val settingsValue = ProtectionSettings(protectedTargetIds = next)
        // アダプタが参照するキャッシュを先に更新する（保存の完了を待たない）。
        protectionCache?.update(settingsValue)
        scope.launch {
            runCatching { settings.setProtectionSettings(settingsValue) }
        }
    }

    /** 表示中の接続先を、現在のお気に入り設定で並べ直す。 */
    private fun reorderTargets() {
        val current = _state.value
        val ready = current.targets as? TargetsUiState.Ready ?: return
        val ordered = orderTargets.order(ready.snapshot.targets, current.favoriteTargetIds)
        _state.update {
            it.copy(targets = TargetsUiState.Ready(ready.snapshot.copy(targets = ordered)))
        }
    }

    /** 権限要求の結果を受けて状態を更新する。 */
    fun onPermissionResult(granted: Boolean) {
        _state.update {
            it.copy(
                bluetooth = if (granted) {
                    checkBluetooth()
                } else {
                    BluetoothAvailability.PermissionDenied
                },
            )
        }
        if (granted) refresh()
    }

    /**
     * イヤホンを選び直す。
     *
     * 選択を保存し、そのイヤホンの接続先を実機から取得する。
     */
    fun selectDevice(device: EarbudsDevice) {
        _state.update {
            it.copy(
                selectedDevice = device,
                targets = TargetsUiState.Loading,
                switch = SwitchUiState.Idle,
            )
        }
        scope.launch { runCatching { settings.setLastSelectedAddress(device.address) } }
        fetchTargets(device)
    }

    /**
     * 接続先一覧を実機から取得し直す。
     *
     * 取得を始めた時点で、表示中の一覧は「現在の状態」と保証できない。
     * 古い一覧を残すと、そのまま押せて誤った切り替えを送ってしまうため、
     * 一覧はローディングに戻す（Issue #45）。
     */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        invalidateTargets()
        refreshJob = scope.launch {
            _state.update { it.copy(isRefreshing = true) }
            try {
                val availability = checkBluetooth()
                _state.update { it.copy(bluetooth = availability) }
                if (availability != BluetoothAvailability.Ready) {
                    showTargetsUnavailable(availability.toFailureReason())
                    return@launch
                }

                when (val scanned = scanner.scan()) {
                    is ScanResult.Unavailable -> {
                        targetsGeneration++
                        _state.update {
                            it.copy(
                                devices = emptyList(),
                                selectedDevice = null,
                                targets = TargetsUiState.Unavailable(scanned.reason),
                            )
                        }
                    }
                    is ScanResult.Found -> {
                        val devices = scanned.devices
                        // 検出が終わってから選択を解決する。ここが唯一の解決点。
                        val selected = resolveSelection(devices)
                        _state.update { it.copy(devices = devices, selectedDevice = selected) }
                        if (selected != null) {
                            // 自動選択された機種も「前回選択」として記憶する（仕様書 F-07）。
                            runCatching { settings.setLastSelectedAddress(selected.address) }
                            fetchTargets(selected)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 検出・設定の読み取りで例外が出ても、画面を落とさず
                // 「取得できなかった」として再試行できる状態にする。
                showTargetsUnavailable(FailureReason.Unknown)
            } finally {
                _state.update { it.copy(isRefreshing = false) }
            }
        }
    }

    /**
     * 接続先へ切り替える。
     *
     * 送信中は受け付けない（二重送信防止）。結果は [SwitchUiState] に反映する。
     */
    fun switchTo(target: MultipointTarget) {
        val current = _state.value
        val device = current.selectedDevice ?: return
        if (!current.canSwitch) return
        if (switchJob?.isActive == true) return

        _state.update { it.copy(switch = SwitchUiState.InFlight(target.id)) }
        // 手動の操作は自動制御より優先する。直後に自動で戻されると
        // 「押したのに戻る」という不可解な挙動になるため、一定時間は保留する。
        autoSwitchRuntime = autoSwitchRuntime.copy(
            manualOverrideUntil = Instant.ofEpochMilli(now() + manualOverrideMillis),
        )
        switchJob = scope.launch {
            // 1. 送る前に実機から取り直す。表示は「取得した時点」の状態であり、
            //    外部端末からの操作で既に変わっていることがある。古い一覧を根拠に
            //    切り替えを送ると、意図しない端末を切断しかねない。
            val result = try {
                when (val latest = targetRepository.fetch(device)) {
                    is TargetListResult.Unavailable -> {
                        failSwitch(device, target, latest.reason)
                        return@launch
                    }
                    is TargetListResult.Available -> {
                        val exists = latest.targets.any { it.id.equals(target.id, ignoreCase = true) }
                        if (!exists) {
                            failSwitch(device, target, FailureReason.TargetNotFound)
                            return@launch
                        }
                    }
                }

                // 手動の切り替えでは切断対象を指定しない（アダプタが安全側で選ぶ）。
                switchTarget.execute(device, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 切り替え失敗時に Bluetooth が切断された等で例外が投げられても、
                // 未捕捉のままにするとコルーチンが落ちてアプリごと終了する。
                // 送信中（InFlight）のまま固まらず、失敗として表示する。
                SwitchResult.Failed(FailureReason.Unknown)
            }
            _state.update { state ->
                when (result) {
                    is SwitchResult.Confirmed -> state.copy(
                        switch = SwitchUiState.Succeeded(result.target.displayName, result.elapsedMillis),
                    )
                    is SwitchResult.Failed -> state.copy(
                        switch = SwitchUiState.Failed(target.displayName, result.reason),
                    )
                }
            }
            // 成功・失敗にかかわらず、表示中の一覧を実際の状態に合わせ直す。
            fetchTargets(device)

            // 成功と表示した場合でも、接続先の端末と確立できずに
            // 十数秒で切れることがある。少し待って確認し、
            // 切れていれば「接続が続かなかった」と伝える。
            if (result is SwitchResult.Confirmed) {
                watchRetention(device, result.target)
            }
        }
    }

    /**
     * 接続先の接続・切断を切り替える。
     *
     * 純正アプリと同じく、接続先ごとにチェックボックスで接続・切断を切り替えられる
     * ようにするための入口。接続は [switchTo] に委ね、切断は専用のユースケースで行う。
     */
    fun setTargetConnected(target: MultipointTarget, connected: Boolean) {
        if (connected) {
            switchTo(target)
            return
        }

        val current = _state.value
        val device = current.selectedDevice ?: return
        if (!current.canSwitch) return
        if (switchJob?.isActive == true) return

        val useCase = disconnectTarget
        if (useCase == null) {
            _state.update {
                it.copy(
                    switch = SwitchUiState.Failed(
                        target.displayName,
                        FailureReason.UnsupportedModel,
                    ),
                )
            }
            return
        }

        _state.update { it.copy(switch = SwitchUiState.InFlight(target.id)) }
        // 手動の操作は自動制御より優先する（[switchTo] と同じ扱い）。
        autoSwitchRuntime = autoSwitchRuntime.copy(
            manualOverrideUntil = Instant.ofEpochMilli(now() + manualOverrideMillis),
        )
        switchJob = scope.launch {
            // 送る前に取り直す。古い一覧を根拠に切断すると、
            // 既に切れている端末へ無駄な要求を送ることになる。
            val result = try {
                when (val latest = targetRepository.fetch(device)) {
                    is TargetListResult.Unavailable -> {
                        failSwitch(device, target, latest.reason)
                        return@launch
                    }
                    is TargetListResult.Available -> {
                        val exists = latest.targets.any { it.id.equals(target.id, ignoreCase = true) }
                        if (!exists) {
                            failSwitch(device, target, FailureReason.TargetNotFound)
                            return@launch
                        }
                    }
                }

                useCase.execute(device, target.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 切断時に接続が切れる等の例外でアプリを落とさない。
                SwitchResult.Failed(FailureReason.Unknown)
            }
            _state.update { state ->
                when (result) {
                    is SwitchResult.Confirmed -> state.copy(
                        switch = SwitchUiState.Disconnected(
                            target.displayName,
                            result.elapsedMillis,
                        ),
                    )
                    is SwitchResult.Failed -> state.copy(
                        switch = SwitchUiState.Failed(target.displayName, result.reason),
                    )
                }
            }
            fetchTargets(device)
        }
    }

    /**
     * 切り替えを送らずに失敗として表示し、一覧を実機から取り直す。
     *
     * 取り直すのは、失敗の理由が「一覧が古い」ことである場合があるため。
     * 取れなければ [TargetsUiState.Unavailable] になり、古い一覧は残らない。
     */
    private fun failSwitch(
        device: EarbudsDevice,
        target: MultipointTarget,
        reason: FailureReason,
    ) {
        _state.update { it.copy(switch = SwitchUiState.Failed(target.displayName, reason)) }
        fetchTargets(device)
    }

    /**
     * 切り替え後に接続が維持されているかを再確認する。
     *
     * イヤホンは接続先と確立できなくても、一覧上はいったん接続中と報告し、
     * しばらくして切断中へ戻すことがある（実機で確認）。
     * 成功表示のままにすると「一瞬つながって切れた」理由が分からないため、
     * 待ってから確認し、切れていれば理由を表示する。
     *
     * **確認は2段階にする。** 実機では数秒で切れる場合と十数秒で切れる場合がある。
     * 最終確認だけで見ると、数秒で切れたケースの訂正が遅れて
     * 「成功」のまま誤解させる時間が長くなる。
     */
    private fun watchRetention(device: EarbudsDevice, target: MultipointTarget) {
        if (retentionWatchMillis <= 0) return
        retentionJob?.cancel()
        retentionJob = scope.launch {
            try {
                // 中間と最終の2回確認する。短命な切断を早めに拾う。
                val checkpoints = listOf(retentionWatchMillis / 2, retentionWatchMillis)
                var waited = 0L
                for (checkpoint in checkpoints) {
                    delay(checkpoint - waited)
                    waited = checkpoint

                    val stillConnected = switchTarget.isStillConnected(device, target)
                    if (stillConnected == false) {
                        // 表示が既に別の結果へ変わっていたら、
                        // 古い確認結果で上書きしない。
                        val shown = _state.value.switch
                        if (shown !is SwitchUiState.Succeeded) return@launch

                        _state.update {
                            it.copy(
                                switch = SwitchUiState.Failed(
                                    target.displayName,
                                    FailureReason.SwitchNotRetained,
                                ),
                            )
                        }
                        fetchTargets(device)
                        return@launch
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 維持確認の内部エラーでアプリを落とさない。
                // 接続が維持されたか判断できないため、成功のままにはしない。
                val shown = _state.value.switch
                if (shown is SwitchUiState.Succeeded) {
                    _state.update {
                        it.copy(
                            switch = SwitchUiState.Failed(
                                target.displayName,
                                FailureReason.Unknown,
                            ),
                        )
                    }
                    fetchTargets(device)
                }
            }
        }
    }

    /** 切り替え結果の表示を閉じる。 */
    fun dismissSwitchResult() {
        _state.update { it.copy(switch = SwitchUiState.Idle) }
    }

    /**
     * 表示中の一覧を「最新と保証できない」状態に戻す。
     *
     * 取得を始める前に呼ぶ。古い一覧を残したまま操作させないための措置で、
     * 表示は [TargetsUiState.Loading] になる。
     */
    private fun invalidateTargets() {
        targetsGeneration++
        _state.update { state ->
            if (state.targets == TargetsUiState.Loading) {
                state
            } else {
                state.copy(targets = TargetsUiState.Loading)
            }
        }
    }

    /** 取得できない理由を表示する。古い一覧は残さない。 */
    private fun showTargetsUnavailable(reason: FailureReason) {
        targetsGeneration++
        _state.update { it.copy(targets = TargetsUiState.Unavailable(reason)) }
    }

    /**
     * 実機から接続先一覧を取得する。
     *
     * キャッシュは読まない。**必ず機種アダプタへ問い合わせる。**
     *
     * **世代番号で古い結果を捨てる。** この関数は呼び出しごとに独立した
     * コルーチンを起動するため、応答が遅い取得が後から完了して
     * 新しい状態を上書きし得る（実機で「切り替えたのに古い一覧に戻る」）。
     * 開始時点の世代を記録し、最新でなければ UI を書き換えない。
     */
    private fun fetchTargets(device: EarbudsDevice) {
        val generation = ++targetsGeneration
        _state.update { state ->
            if (state.selectedDevice?.address != device.address) {
                state
            } else {
                state.copy(targets = TargetsUiState.Loading)
            }
        }
        scope.launch {
            if (device.connection == ConnectionStatus.DISCONNECTED) {
                // 切断中と確定しているなら、通信しても取れない。
                applyTargets(
                    generation = generation,
                    device = device,
                    next = TargetsUiState.Unavailable(FailureReason.EarbudsNotConnected),
                )
                return@launch
            }

            val next = try {
                when (val fresh = targetRepository.fetch(device)) {
                    is TargetListResult.Unavailable -> TargetsUiState.Unavailable(fresh.reason)
                    is TargetListResult.Available -> TargetsUiState.Ready(
                        TargetSnapshot(
                            // お気に入りを先頭に出す。並び順は安定させる（毎回変わらない）。
                            targets = orderTargets.order(
                                fresh.targets,
                                _state.value.favoriteTargetIds,
                            ),
                            observedAt = now(),
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 取得中の例外でアプリを落とさない。取得できなかったとして扱う。
                TargetsUiState.Unavailable(FailureReason.Unknown)
            }
            applyTargets(generation = generation, device = device, next = next)
        }
    }

    /** 世代と選択機種がまだ最新の場合だけ、取得結果を画面へ反映する。 */
    private fun applyTargets(generation: Long, device: EarbudsDevice, next: TargetsUiState) {
        if (generation != targetsGeneration) return
        if (_state.value.selectedDevice?.address != device.address) return
        _state.update { it.copy(targets = next) }
        maybeAutoSwitch(device)
    }

    /**
     * 自動切り替えを判定し、必要なら実行する。
     *
     * 接続先一覧を実機から取り直した直後に呼ぶ。一覧を取得できていない
     * 状態では判定しない（古い状態をもとに切断しない）。
     *
     * 判定そのものは [PlanAutoSwitchUseCase] に閉じており、ここは
     * 設定・優先順位・音声状態を渡して、結果を実行に移すだけにする。
     */
    private fun maybeAutoSwitch(device: EarbudsDevice) {
        try {
            maybeAutoSwitchChecked(device)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 自動切り替えの判定・実行準備で例外が出ても画面は止めない。
            // 設定したのに動かない理由が分かるよう、失敗として表示する。
            _state.update {
                it.copy(autoSwitchStatus = AutoSwitchStatus.Failed(FailureReason.Unknown))
            }
        }
    }

    private fun maybeAutoSwitchChecked(device: EarbudsDevice) {
        val current = _state.value
        val snapshot = (current.targets as? TargetsUiState.Ready)?.snapshot ?: return
        if (!current.autoSwitch.enabled) return
        if (switchJob?.isActive == true) return
        if (autoSwitchJob?.isActive == true) return

        val input = AutoSwitchInput(
            snapshot = snapshot,
            priority = current.priority,
            settings = current.autoSwitch,
            audio = audioActivity.current(),
            thisDeviceId = localDeviceId(),
            thisDeviceName = localDeviceName(),
            maxConnections = maxConnections,
            protectedTargetIds = current.protectedTargetIds,
            now = Instant.ofEpochMilli(now()),
            runtime = autoSwitchRuntime,
        )

        when (val decision = planAutoSwitch.plan(input)) {
            is AutoSwitchDecision.NothingToDo -> {
                _state.update { it.copy(autoSwitchStatus = AutoSwitchStatus.Idle) }
            }
            is AutoSwitchDecision.Skip -> {
                _state.update {
                    it.copy(
                        autoSwitchStatus = if (decision.reason == AutoSwitchSkipReason.Paused) {
                            AutoSwitchStatus.Paused
                        } else {
                            AutoSwitchStatus.Waiting(decision.reason)
                        },
                    )
                }
            }
            is AutoSwitchDecision.Switch -> performAutoSwitch(device, decision)
        }
    }

    /**
     * 自動切り替えを実行し、結果を記録する。
     *
     * 成否はコマンドの応答ではなく、一覧を取り直した状態で判定する
     * （プロジェクトの原則）。失敗したら、切った端末を戻す試みはせず、
     * 冷却時間を置いて同じ操作を繰り返さない。
     */
    private fun performAutoSwitch(device: EarbudsDevice, decision: AutoSwitchDecision.Switch) {
        val target = (_state.value.targets as? TargetsUiState.Ready)
            ?.snapshot
            ?.targets
            ?.firstOrNull { MacAddress.sameDevice(it.id, decision.targetId) }
            ?: return

        autoSwitchJob = scope.launch {
            val result = try {
                switchTarget.execute(device, target, decision.victimId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 自動切り替えの例外でアプリを落とさない。
                SwitchResult.Failed(FailureReason.Unknown)
            }
            fetchTargets(device)
            when (result) {
                is SwitchResult.Confirmed -> {
                    autoSwitchRuntime = planAutoSwitch.recordSuccess(
                        autoSwitchRuntime,
                        decision.targetId,
                        Instant.ofEpochMilli(now()),
                    )
                    _state.update {
                        it.copy(
                            autoSwitchStatus = AutoSwitchStatus.Switched(target.displayName),
                        )
                    }
                }
                is SwitchResult.Failed -> {
                    autoSwitchRuntime = planAutoSwitch.recordFailure(
                        autoSwitchRuntime,
                        decision.targetId,
                        Instant.ofEpochMilli(now()),
                    )
                    _state.update {
                        it.copy(autoSwitchStatus = AutoSwitchStatus.Failed(result.reason))
                    }
                }
            }
        }
    }

    /** 自動切り替えを一時停止・再開する。 */
    fun setAutoPaused(paused: Boolean) {
        autoSwitchRuntime = autoSwitchRuntime.copy(
            pausedUntil = if (paused) {
                Instant.ofEpochMilli(now() + PAUSE_MILLIS)
            } else {
                Instant.EPOCH
            },
        )
        _state.update {
            it.copy(
                isAutoPaused = paused,
                autoSwitchStatus = when {
                    !it.autoSwitch.enabled -> AutoSwitchStatus.Inactive
                    paused -> AutoSwitchStatus.Paused
                    else -> AutoSwitchStatus.Idle
                },
            )
        }
        _state.value.selectedDevice?.let { maybeAutoSwitch(it) }
    }

    /** 自動切り替えの有効・無効を切り替える。 */
    fun setAutoSwitchEnabled(enabled: Boolean) {
        val next = _state.value.autoSwitch.copy(enabled = enabled)
        _state.update {
            it.copy(
                autoSwitch = next,
                autoSwitchStatus = if (enabled) AutoSwitchStatus.Idle else AutoSwitchStatus.Inactive,
            )
        }
        scope.launch { runCatching { settings.setAutoSwitchSettings(next) } }
        if (enabled) {
            _state.value.selectedDevice?.let { maybeAutoSwitch(it) }
        }
    }

    /** 音声状態が不明なときにも実行するかを切り替える。 */
    fun setRunWhenAudioStateUnknown(enabled: Boolean) {
        val next = _state.value.autoSwitch.copy(runWhenAudioStateUnknown = enabled)
        _state.update { it.copy(autoSwitch = next) }
        scope.launch { runCatching { settings.setAutoSwitchSettings(next) } }
    }

    /**
     * 優先順位を1つ上・下へ動かす。
     *
     * 一覧に無い接続先は順位を持たないため、動かす対象は一覧の並びから決める。
     */
    fun movePriority(targetId: String, up: Boolean) {
        val current = _state.value
        val existing = (current.targets as? TargetsUiState.Ready)
            ?.snapshot
            ?.targets
            ?.map { it.id }
            .orEmpty()
        val base = ConnectionPriority(current.priority.arrange(existing))
        val next = if (up) base.moveUp(targetId) else base.moveDown(targetId)
        if (next.orderedTargetIds == current.priority.orderedTargetIds) return
        _state.update { it.copy(priority = next) }
        scope.launch { runCatching { settings.setConnectionPriority(next) } }
        _state.value.selectedDevice?.let { maybeAutoSwitch(it) }
    }

    /**
     * ショートカット（プリセット）を登録・更新する。
     *
     * 同じイヤホン×接続先の組み合わせは1つにまとめる。
     * キーが他のプリセットと衝突した場合は [reportPresetIssues] で知らせる。
     */
    fun setPreset(targetId: String, targetName: String, hotkey: Hotkey?) {
        val device = _state.value.selectedDevice ?: return
        val preset = SwitchPreset(device.address, device.displayName, targetId, targetName, hotkey)
        val next = _state.value.presets.filterNot { it.key.equals(preset.key, ignoreCase = true) } + preset
        updatePresets(next)
    }

    /** ショートカットのキーを付け替える。null で解除。 */
    fun setPresetHotkey(key: String, hotkey: Hotkey?) {
        val next = _state.value.presets.map { if (it.key == key) it.copy(hotkey = hotkey) else it }
        updatePresets(next)
    }

    /** ショートカットを削除する。 */
    fun removePreset(key: String) {
        updatePresets(_state.value.presets.filterNot { it.key == key })
    }

    /** ホットキー登録の結果（キー→理由）を画面へ反映する。 */
    fun reportPresetIssues(issues: Map<String, String>) {
        _state.update { it.copy(presetIssues = issues) }
    }

    /** ショートカットから切り替える。イヤホンが未接続なら一覧の取り直しから行う。 */
    fun runPreset(key: String) {
        val preset = _state.value.presets.firstOrNull { it.key == key } ?: return
        val device = _state.value.devices.firstOrNull {
            it.address.equals(preset.earbudsAddress, ignoreCase = true)
        } ?: return
        if (_state.value.selectedDevice?.address != device.address) {
            selectDevice(device)
        }
        scope.launch {
            val latest = runCatching { targetRepository.fetch(device) }.getOrNull()
            val target = (latest as? TargetListResult.Available)
                ?.targets
                ?.firstOrNull { it.id.equals(preset.targetId, ignoreCase = true) }
            if (target == null) {
                _state.update {
                    it.copy(switch = SwitchUiState.Failed(preset.targetName, FailureReason.TargetNotFound))
                }
                return@launch
            }
            switchTo(target)
        }
    }

    /**
     * 接続先を ID 指定で切り替える（ウィジェットの行から呼ばれる）。
     *
     * 保存済みの一覧をそのまま使わず、必ず取り直してから切り替える。
     * 古い一覧で誤って別の接続先を切るのを避けるため（Issue #54）。
     */
    fun switchToTargetById(targetId: String) {
        if (switchJob?.isActive == true) return
        val current = _state.value
        val device = current.selectedDevice ?: current.devices.firstOrNull() ?: return
        scope.launch {
            if (_state.value.selectedDevice?.address != device.address) {
                _state.update { it.copy(selectedDevice = device, targets = TargetsUiState.Loading) }
                runCatching { settings.setLastSelectedAddress(device.address) }
            }
            val fresh = runCatching { targetRepository.fetch(device) }.getOrNull() ?: return@launch
            val targets = when (fresh) {
                is TargetListResult.Unavailable -> {
                    applyTargets(
                        generation = ++targetsGeneration,
                        device = device,
                        next = TargetsUiState.Unavailable(fresh.reason),
                    )
                    return@launch
                }
                is TargetListResult.Available -> orderTargets.order(
                    fresh.targets,
                    _state.value.favoriteTargetIds,
                )
            }
            applyTargets(
                generation = ++targetsGeneration,
                device = device,
                next = TargetsUiState.Ready(TargetSnapshot(targets, now())),
            )
            val target = targets.firstOrNull { it.id.equals(targetId, ignoreCase = true) }
                ?: return@launch
            switchTo(target)
        }
    }

    private fun updatePresets(next: List<SwitchPreset>) {
        _state.update { it.copy(presets = next, presetIssues = emptyMap()) }
        // ホットキー登録（プラットフォーム依存）の失敗で画面を落とさない。
        runCatching { onPresetsChanged?.invoke(next) }
        scope.launch { runCatching { settings.setSwitchPresets(next) } }
    }

    /**
     * 選択を決める。
     *
     * 優先順位:
     * 1. **接続中のイヤホン**（今つながっているものを最初に選ぶ）
     * 2. 現在の選択（接続中でなくても、ユーザーが選んだものは維持する）
     * 3. 前回選択（仕様書 F-07）
     * 4. 先頭
     *
     * 接続中を最優先にするのは、**ユーザーが最も操作したいのは今つながっている
     * イヤホン**だから。複数ペアリングしていると、前回選んだ別の機種が
     * 選ばれたままで「なぜか切り替えられない」状態になっていた。
     *
     * 前回選択の復元をここに置くことで、検出結果が揃う前に復元を試みる競合を避ける。
     */
    private suspend fun resolveSelection(devices: List<EarbudsDevice>): EarbudsDevice? {
        if (devices.isEmpty()) return null

        // 1. 接続中のイヤホンを最優先。複数あれば先頭（検出順）を使う。
        val connected = devices.firstOrNull { it.connection == ConnectionStatus.CONNECTED }
        if (connected != null) return connected

        // 2. 現在の選択を維持する。
        val current = _state.value.selectedDevice
        val kept = current?.let { selected -> devices.firstOrNull { it.address == selected.address } }
        if (kept != null) return kept

        // 3. 前回選択を復元する。
        val remembered = settings.lastSelectedAddress()
        if (remembered != null) {
            val restored = devices.firstOrNull { it.address == remembered }
            if (restored != null) return restored
        }

        // 4. 先頭。
        return devices.first()
    }
}

/** 一時停止の長さ。 */
private const val PAUSE_MILLIS = 60 * 60_000L

/** Bluetooth が使えない理由を、表示用の失敗理由へ変換する。 */
private fun BluetoothAvailability.toFailureReason(): FailureReason = when (this) {
    BluetoothAvailability.Off -> FailureReason.BluetoothOff
    BluetoothAvailability.PermissionDenied -> FailureReason.PermissionDenied
    BluetoothAvailability.NotSupported -> FailureReason.UnsupportedModel
    is BluetoothAvailability.Unknown -> FailureReason.Unknown
    // 呼び出し側で Ready は除外している。網羅性のための既定値。
    BluetoothAvailability.Ready -> FailureReason.Unknown
}









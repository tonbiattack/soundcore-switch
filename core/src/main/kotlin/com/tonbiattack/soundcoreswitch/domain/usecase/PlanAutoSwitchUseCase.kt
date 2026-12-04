package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AutoSwitchSettings
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.TargetSnapshot
import java.time.Duration
import java.time.Instant

/** 自動切り替えを実行しなかった理由。UI の説明に使う。 */
enum class AutoSwitchSkipReason {
    /** 設定で無効。 */
    Disabled,

    /** 一時停止中。 */
    Paused,

    /** 手動で切り替えた直後（手動優先）。 */
    ManualOverride,

    /** 再生中。 */
    AudioPlaying,

    /** 通話中。 */
    AudioInCall,

    /** 音声状態を取得できず、実行が許可されていない。 */
    AudioUnknown,

    /** クールダウン中、または直前に動作した。 */
    CoolingDown,

    /** 同じ接続先で試行回数の上限に達した。 */
    AttemptsExhausted,

    /** 接続枠が埋まっていて、切ってよい端末が無い。 */
    NoSlotAvailable,

    /** 操作元の端末を特定できないため、切ってよい端末を決められない。 */
    SelfUnknown,

    /** 切り替えたい接続先が無い（既に目標の状態）。 */
    NoConnectableTarget,
}

/** 自動切り替えの判定結果。 */
sealed interface AutoSwitchDecision {
    /** 目標の状態になっている。何もしない。 */
    data object NothingToDo : AutoSwitchDecision

    /** 実行しない。 */
    data class Skip(val reason: AutoSwitchSkipReason) : AutoSwitchDecision

    /**
     * 切り替える。
     *
     * @property targetId 接続したい端末。
     * @property victimId 枠を空けるために切る端末。不要なら null。
     */
    data class Switch(val targetId: String, val victimId: String?) : AutoSwitchDecision
}

/** 自動切り替えの実行履歴。プロセス内だけで保持する。 */
data class AutoSwitchRuntime(
    val pausedUntil: Instant? = null,
    val manualOverrideUntil: Instant? = null,
    val lastActionAt: Instant? = null,
    val coolingUntil: Map<String, Instant> = emptyMap(),
    /** 正規化した MAC ごとの連続失敗回数。 */
    val failureCounts: Map<String, Int> = emptyMap(),
)

/** 判定の入力。 */
data class AutoSwitchInput(
    val snapshot: TargetSnapshot,
    val priority: ConnectionPriority,
    val settings: AutoSwitchSettings,
    val audio: AudioActivity,
    val thisDeviceId: String?,
    /** [thisDeviceId] が取れない環境（Android 10 以降など）での代替。 */
    val thisDeviceName: String? = null,
    val maxConnections: Int,
    val protectedTargetIds: Set<String>,
    val now: Instant,
    val runtime: AutoSwitchRuntime,
)

/**
 * 自動切り替えの可否と対象を決める。
 *
 * **接続を実際に張り替える処理は持たない。** 判定だけを純粋関数として切り出し、
 * 通信は呼び出し側（[com.tonbiattack.soundcoreswitch.presentation.AppViewModel]）が行う。
 *
 * 目標の状態は「優先順位の上位から最大 [AutoSwitchInput.maxConnections] 台が接続されている」。
 * 接続中の状態を壊すのは、上位の端末を繋ぐために枠を空ける必要があるときだけ。
 */
class PlanAutoSwitchUseCase(
    private val minActionInterval: Duration = Duration.ofSeconds(60),
    private val failureCooldown: Duration = Duration.ofMinutes(5),
    private val maxFailures: Int = 3,
) {

    fun plan(input: AutoSwitchInput): AutoSwitchDecision {
        if (!input.settings.enabled) return AutoSwitchDecision.Skip(AutoSwitchSkipReason.Disabled)

        when (input.audio) {
            AudioActivity.InCall -> return AutoSwitchDecision.Skip(AutoSwitchSkipReason.AudioInCall)
            AudioActivity.Playing -> return AutoSwitchDecision.Skip(AutoSwitchSkipReason.AudioPlaying)
            AudioActivity.Unknown -> if (!input.settings.runWhenAudioStateUnknown) {
                return AutoSwitchDecision.Skip(AutoSwitchSkipReason.AudioUnknown)
            }
            AudioActivity.Idle -> Unit
        }

        val runtime = input.runtime
        if (runtime.pausedUntil?.let { input.now < it } == true) {
            return AutoSwitchDecision.Skip(AutoSwitchSkipReason.Paused)
        }
        if (runtime.manualOverrideUntil?.let { input.now < it } == true) {
            return AutoSwitchDecision.Skip(AutoSwitchSkipReason.ManualOverride)
        }
        if (runtime.lastActionAt?.let { input.now < it.plus(minActionInterval) } == true) {
            return AutoSwitchDecision.Skip(AutoSwitchSkipReason.CoolingDown)
        }

        val targets = input.snapshot.targets
        if (targets.isEmpty()) return AutoSwitchDecision.Skip(AutoSwitchSkipReason.NoConnectableTarget)

        val connected = targets.filter { it.status == ConnectionStatus.CONNECTED }
        val desired = input.priority
            .arrange(targets.map { it.id })
            .take(input.maxConnections)

        // 目標のうち、まだつながっていない端末。自分自身は対象にしない
        // （自分が落ちているならコマンドを送れないし、切ると通信が途切れる）。
        // 自動でつなぐのは、ユーザーが優先順位を付けた端末だけにする。順位を付けていない
        // 端末を勝手につなぐと、意図しない接続が増えて「勝手につながる」問題を悪化させる。
        val waiting = desired.filter { id ->
            val target = targets.firstOrNull { MacAddress.sameDevice(it.id, id) } ?: return@filter false
            input.priority.contains(id) &&
                target.status != ConnectionStatus.CONNECTED &&
                !isSelfTarget(target, input) &&
                input.protectedTargetIds.none { MacAddress.sameDevice(it, id) }
        }
        if (waiting.isEmpty()) {
            return if (desired.isEmpty()) {
                AutoSwitchDecision.Skip(AutoSwitchSkipReason.NoConnectableTarget)
            } else {
                AutoSwitchDecision.NothingToDo
            }
        }

        val candidate = waiting.firstOrNull { id -> blockReason(id, input) == null }
            ?: return AutoSwitchDecision.Skip(
                waiting.firstNotNullOfOrNull { id -> blockReason(id, input) }
                    ?: AutoSwitchSkipReason.AttemptsExhausted,
            )

        val full = connected.size >= input.maxConnections
        if (!full) return AutoSwitchDecision.Switch(candidate, victimId = null)

        // 切ってよい端末を決めるには、自分自身を特定できている必要がある。
        // 特定できないまま切ると、動いている端末自身を切って通信を失う
        // （2026-12-03 の不具合。docs/DESIGN.md「操作元の特定」）。
        if (input.thisDeviceId == null && input.thisDeviceName == null) {
            return AutoSwitchDecision.Skip(AutoSwitchSkipReason.SelfUnknown)
        }

        // 枠を空ける端末は「優先順位がいちばん低い接続中端末」。
        // 目標に含まれる端末、保護した端末、自分自身は切らない。
        val victim = connected
            .filter { c ->
                !isSelfTarget(c, input) &&
                    input.protectedTargetIds.none { MacAddress.sameDevice(it, c.id) } &&
                    desired.none { MacAddress.sameDevice(it, c.id) }
            }
            .maxByOrNull { priorityRank(input.priority, it.id) }

        if (victim == null) return AutoSwitchDecision.Skip(AutoSwitchSkipReason.NoSlotAvailable)

        return AutoSwitchDecision.Switch(candidate, victimId = victim.id)
    }

    /** 一覧の1件が操作元の端末自身か。MAC が取れなければ表示名で照合する。 */
    private fun isSelfTarget(target: MultipointTarget, input: AutoSwitchInput): Boolean {
        if (MacAddress.sameDevice(target.id, input.thisDeviceId)) return true
        val name = input.thisDeviceName?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return false
        return target.displayName.trim().lowercase() == name
    }

    /** その接続先を今つなげない理由。つなげるなら null。 */
    private fun blockReason(targetId: String, input: AutoSwitchInput): AutoSwitchSkipReason? {
        val key = MacAddress.normalize(targetId) ?: targetId
        val cooling = input.runtime.coolingUntil[key]
        if (cooling != null && input.now < cooling) return AutoSwitchSkipReason.CoolingDown
        val failures = input.runtime.failureCounts[key] ?: 0
        return if (failures >= maxFailures) AutoSwitchSkipReason.AttemptsExhausted else null
    }

    /** 未設定の端末は最後尾に回す。 */
    private fun priorityRank(priority: ConnectionPriority, targetId: String): Int {
        val rank = priority.rankOf(targetId)
        return if (rank == ConnectionPriority.UNRANKED) Int.MAX_VALUE else rank
    }

    /** 失敗を記録する。 */
    fun recordFailure(
        runtime: AutoSwitchRuntime,
        targetId: String,
        now: Instant,
    ): AutoSwitchRuntime {
        val key = MacAddress.normalize(targetId) ?: targetId
        return runtime.copy(
            coolingUntil = runtime.coolingUntil + (key to now.plus(failureCooldown)),
            failureCounts = runtime.failureCounts + (key to ((runtime.failureCounts[key] ?: 0) + 1)),
            lastActionAt = now,
        )
    }

    /** 成功を記録する。回数とクールダウンを消す。 */
    fun recordSuccess(runtime: AutoSwitchRuntime, targetId: String, now: Instant): AutoSwitchRuntime {
        val key = MacAddress.normalize(targetId) ?: targetId
        return runtime.copy(
            coolingUntil = runtime.coolingUntil - key,
            failureCounts = runtime.failureCounts - key,
            lastActionAt = now,
        )
    }

    /** 動作したことだけを記録する（判定の連打を防ぐ）。 */
    fun recordAction(runtime: AutoSwitchRuntime, now: Instant): AutoSwitchRuntime =
        runtime.copy(lastActionAt = now)
}




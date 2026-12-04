package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AutoSwitchSettings
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.TargetSnapshot
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanAutoSwitchUseCaseTest {

    private val useCase = PlanAutoSwitchUseCase()
    private val now: Instant = Instant.parse("2026-12-04T12:00:00Z")

    private val thisPc = "90:FB:C5:9D:28:F4" // 一覧の並び（OS の値とは逆順）
    private val phone = "A6:41:23:FB:80:4C"
    private val tablet = "00:B3:2C:83:80:D8"
    private val spare = "11:22:33:44:55:66"

    private fun target(id: String, name: String, connected: Boolean) = MultipointTarget(
        id = id,
        displayName = name,
        status = if (connected) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
    )

    private fun input(
        targets: List<MultipointTarget>,
        priority: List<String> = listOf(phone, thisPc),
        settings: AutoSwitchSettings = AutoSwitchSettings(enabled = true),
        audio: AudioActivity = AudioActivity.Idle,
        runtime: AutoSwitchRuntime = AutoSwitchRuntime(),
        thisDeviceId: String? = thisPc,
        thisDeviceName: String? = null,
        maxConnections: Int = 2,
        protected: Set<String> = emptySet(),
    ) = AutoSwitchInput(
        snapshot = TargetSnapshot(targets = targets, observedAt = 0L),
        priority = ConnectionPriority(priority),
        settings = settings,
        audio = audio,
        thisDeviceId = thisDeviceId,
        thisDeviceName = thisDeviceName,
        maxConnections = maxConnections,
        protectedTargetIds = protected,
        now = now,
        runtime = runtime,
    )

    @Test
    fun `無効なら何もしない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false)),
                settings = AutoSwitchSettings(enabled = false),
            ),
        )

        assertEquals(AutoSwitchDecision.Skip(AutoSwitchSkipReason.Disabled), decision)
    }

    @Test
    fun `上位の端末が未接続で枠が空いていれば接続する`() {
        val decision = useCase.plan(
            input(targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false))),
        )

        assertEquals(AutoSwitchDecision.Switch(targetId = phone, victimId = null), decision)
    }

    @Test
    fun `上位の端末が既につながっていれば何もしない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", true)),
            ),
        )

        assertEquals(AutoSwitchDecision.NothingToDo, decision)
    }

    @Test
    fun `枠が埋まっていれば優先順位の低い端末を切って空ける`() {
        // 優先順位は phone > thisPc。tablet は圏外（未設定＝最下位）。
        val decision = useCase.plan(
            input(
                targets = listOf(
                    target(thisPc, "DELLTOWER", true),
                    target(tablet, "DESKTOP-ILQVMVD", true),
                    target(phone, "Pixel 10a", false),
                ),
            ),
        )

        assertEquals(AutoSwitchDecision.Switch(targetId = phone, victimId = tablet), decision)
    }

    @Test
    fun `枠が埋まっていて切ってよい端末が無ければ何もしない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(target(thisPc, "DELLTOWER", true), target(tablet, "ILQVMVD", true)),
                priority = listOf(tablet, thisPc),
            ),
        )

        // tablet も thisPc も目標に含まれるため切れない。
        assertEquals(AutoSwitchDecision.NothingToDo, decision)
    }

    @Test
    fun `保護した端末は切らない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(
                    target(thisPc, "DELLTOWER", true),
                    target(spare, "Redmi Pad", true),
                    target(phone, "Pixel 10a", false),
                ),
                priority = listOf(phone, thisPc),
                protected = setOf(spare),
            ),
        )

        assertEquals(AutoSwitchDecision.Skip(AutoSwitchSkipReason.NoSlotAvailable), decision)
    }

    @Test
    fun `通話中と再生中は切り替えない`() {
        val targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false))

        assertEquals(
            AutoSwitchDecision.Skip(AutoSwitchSkipReason.AudioInCall),
            useCase.plan(input(targets, audio = AudioActivity.InCall)),
        )
        assertEquals(
            AutoSwitchDecision.Skip(AutoSwitchSkipReason.AudioPlaying),
            useCase.plan(input(targets, audio = AudioActivity.Playing)),
        )
    }

    @Test
    fun `音声状態が不明なら既定では切り替えない`() {
        val targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false))

        assertEquals(
            AutoSwitchDecision.Skip(AutoSwitchSkipReason.AudioUnknown),
            useCase.plan(input(targets, audio = AudioActivity.Unknown)),
        )

        // 明示的に許可した場合だけ実行する。
        val allowed = useCase.plan(
            input(
                targets,
                audio = AudioActivity.Unknown,
                settings = AutoSwitchSettings(enabled = true, runWhenAudioStateUnknown = true),
            ),
        )
        assertEquals(AutoSwitchDecision.Switch(targetId = phone, victimId = null), allowed)
    }

    @Test
    fun `一時停止中と手動優先の間は切り替えない`() {
        val targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false))

        assertEquals(
            AutoSwitchDecision.Skip(AutoSwitchSkipReason.Paused),
            useCase.plan(input(targets, runtime = AutoSwitchRuntime(pausedUntil = now.plusSeconds(60)))),
        )
        assertEquals(
            AutoSwitchDecision.Skip(AutoSwitchSkipReason.ManualOverride),
            useCase.plan(
                input(targets, runtime = AutoSwitchRuntime(manualOverrideUntil = now.plusSeconds(60))),
            ),
        )
    }

    @Test
    fun `直前に動作していれば間隔が空くまで切り替えない`() {
        val targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false))

        val decision = useCase.plan(
            input(targets, runtime = AutoSwitchRuntime(lastActionAt = now.minus(Duration.ofSeconds(10)))),
        )

        assertEquals(AutoSwitchDecision.Skip(AutoSwitchSkipReason.CoolingDown), decision)

        // 間隔が空けば実行する。
        val later = useCase.plan(
            input(targets, runtime = AutoSwitchRuntime(lastActionAt = now.minus(Duration.ofSeconds(120)))),
        )
        assertEquals(AutoSwitchDecision.Switch(targetId = phone, victimId = null), later)
    }

    @Test
    fun `自分を特定できないときは枠を空けない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(
                    target(thisPc, "DELLTOWER", true),
                    target(spare, "Redmi Pad", true),
                    target(phone, "Pixel 10a", false),
                ),
                priority = listOf(phone, thisPc),
                thisDeviceId = null,
                thisDeviceName = null,
            ),
        )

        assertEquals(AutoSwitchDecision.Skip(AutoSwitchSkipReason.SelfUnknown), decision)
    }

    @Test
    fun `MAC が取れなくても名前で自分を外して切る`() {
        val decision = useCase.plan(
            input(
                targets = listOf(
                    target(thisPc, "DELLTOWER", true),
                    target(spare, "Redmi Pad", true),
                    target(phone, "Pixel 10a", false),
                ),
                priority = listOf(phone, thisPc),
                thisDeviceId = null,
                thisDeviceName = " delltower ",
            ),
        )

        assertEquals(AutoSwitchDecision.Switch(targetId = phone, victimId = spare), decision)
    }

    @Test
    fun `失敗のクールダウンと試行上限でループしない`() {
        val targets = listOf(target(thisPc, "DELLTOWER", true), target(phone, "Pixel 10a", false))
        val key = phone.replace(":", "")

        val cooling = useCase.plan(
            input(targets, runtime = AutoSwitchRuntime(coolingUntil = mapOf(key to now.plusSeconds(60)))),
        )
        assertEquals(AutoSwitchDecision.Skip(AutoSwitchSkipReason.CoolingDown), cooling)

        val exhausted = useCase.plan(
            input(targets, runtime = AutoSwitchRuntime(failureCounts = mapOf(key to 3))),
        )
        assertEquals(AutoSwitchDecision.Skip(AutoSwitchSkipReason.AttemptsExhausted), exhausted)
    }

    @Test
    fun `自分自身は接続対象にしない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(target(thisPc, "DELLTOWER", false), target(phone, "Pixel 10a", false)),
                priority = listOf(thisPc),
            ),
        )

        assertEquals(AutoSwitchDecision.NothingToDo, decision)
    }

    @Test
    fun `優先順位を付けていない端末は自動でつながない`() {
        val decision = useCase.plan(
            input(
                targets = listOf(target(thisPc, "DELLTOWER", true), target(spare, "Redmi Pad", false)),
                priority = listOf(thisPc),
            ),
        )

        assertEquals(AutoSwitchDecision.NothingToDo, decision)
    }

    @Test
    fun `一覧の MAC が逆順でも自分自身を切らない`() {
        // 優先順位は tablet > phone。thisPc は一覧の並び。
        val decision = useCase.plan(
            input(
                targets = listOf(
                    target(thisPc, "DELLTOWER", true),
                    target(spare, "Redmi Pad", true),
                    target(phone, "Pixel 10a", false),
                ),
                priority = listOf(phone, tablet),
                // OS が返す正順の MAC を渡す。
                thisDeviceId = "F4:28:9D:C5:FB:90",
            ),
        )

        // 自分ではなく spare を切る。
        assertEquals(AutoSwitchDecision.Switch(targetId = phone, victimId = spare), decision)
    }

    @Test
    fun `失敗と成功の記録`() {
        val failed = useCase.recordFailure(AutoSwitchRuntime(), phone, now)
        assertEquals(1, failed.failureCounts[phone.replace(":", "")])
        assertEquals(now, failed.lastActionAt)
        assertTrue(failed.coolingUntil.getValue(phone.replace(":", "")) > now)

        val succeeded = useCase.recordSuccess(failed, phone, now.plusSeconds(300))
        assertEquals(0, succeeded.failureCounts[phone.replace(":", "")] ?: 0)
        assertTrue(succeeded.coolingUntil[phone.replace(":", "")] == null)
    }
}


package com.tonbiattack.soundcoreswitch.presentation

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.adapter.ScanResult
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivityMonitor
import com.tonbiattack.soundcoreswitch.domain.model.AutoSwitchSettings
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.SupportLevel
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.SwitchUiState
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase
import com.tonbiattack.soundcoreswitch.testing.FakeBluetoothChecker
import com.tonbiattack.soundcoreswitch.testing.FakeMultipointAdapter
import com.tonbiattack.soundcoreswitch.testing.FakeRegistry
import com.tonbiattack.soundcoreswitch.testing.FakeScanner
import com.tonbiattack.soundcoreswitch.testing.FakeTargetRepository
import com.tonbiattack.soundcoreswitch.testing.InMemorySettings
import com.tonbiattack.soundcoreswitch.testing.earbuds
import com.tonbiattack.soundcoreswitch.testing.target
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 画面の状態遷移を検証する。
 *
 * 仕様書 §5 の「古い一覧を現在の状態として表示しない」「二重送信防止」
 * 「タイムアウト時は安全に再試行可能」を重点的に確認する。
 *
 * 接続先一覧のキャッシュは廃止した（Issue #45）。取得は必ず実機（リポジトリ）へ行き、
 * 失敗時は古い一覧を残さない。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {

    private val modelId = "space-a40"
    private val device = earbuds()

    private class Harness(
        val viewModel: AppViewModel,
        val scanner: FakeScanner,
        val repository: FakeTargetRepository,
        val adapter: FakeMultipointAdapter,
        val bluetooth: FakeBluetoothChecker,
        val settings: InMemorySettings,
    )

    private fun harness(
        scope: TestScope,
        devices: List<com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice> = listOf(device),
        adapter: FakeMultipointAdapter = FakeMultipointAdapter(modelId = modelId),
        repository: FakeTargetRepository = FakeTargetRepository(),
        bluetooth: BluetoothAvailability = BluetoothAvailability.Ready,
        settings: InMemorySettings = InMemorySettings(),
        now: () -> Long = { 1_000L },
        localDeviceId: () -> String? = { null },
        localDeviceName: () -> String? = { null },
        audioActivity: AudioActivityMonitor = AudioActivityMonitor { AudioActivity.Unknown },
    ): Harness {
        val scanner = FakeScanner(ScanResult.Found(devices))
        val checker = FakeBluetoothChecker(bluetooth)
        val viewModel = AppViewModel(
            scanner = scanner,
            targetRepository = repository,
            settings = settings,
            switchTarget = SwitchTargetUseCase(
                registry = FakeRegistry(mapOf(modelId to adapter)),
                bluetooth = checker,
            ),
            bluetooth = checker,
            scope = scope,
            now = now,
            localDeviceId = localDeviceId,
            localDeviceName = localDeviceName,
            audioActivity = audioActivity,
        )
        return Harness(viewModel, scanner, repository, adapter, checker, settings)
    }

    @Test
    fun `起動するとイヤホンを検出して先頭を選択する`() = runTest {
        val h = harness(this)

        h.viewModel.start()
        advanceUntilIdle()

        val state = h.viewModel.state.value
        assertEquals(1, state.devices.size)
        assertEquals(device.address, state.selectedDevice?.address)
    }

    @Test
    fun `前回選択した機種を復元する`() = runTest {
        // 接続中が無い状態で、前回選択が復元されることを確認する。
        // 接続中があればそちらが優先される（AppViewModelSelectionTest 参照）。
        val other = earbuds(
            address = "11:22:33:44:55:66",
            displayName = "Space A40 2台目",
            connection = ConnectionStatus.DISCONNECTED,
        )
        val h = harness(
            scope = this,
            devices = listOf(device.copy(connection = ConnectionStatus.DISCONNECTED), other),
            settings = InMemorySettings(address = other.address),
        )

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(other.address, h.viewModel.state.value.selectedDevice?.address)
    }

    @Test
    fun `Bluetoothオフなら検出せず理由を表示する`() = runTest {
        val h = harness(this, bluetooth = BluetoothAvailability.Off)

        h.viewModel.start()
        advanceUntilIdle()

        val state = h.viewModel.state.value
        assertEquals(BluetoothAvailability.Off, state.bluetooth)
        assertEquals(0, h.scanner.scanCount)
        assertEquals(
            TargetsUiState.Unavailable(FailureReason.BluetoothOff),
            state.targets,
        )
        assertFalse(state.canSwitch)
    }

    @Test
    fun `権限不足なら検出せず理由を表示する`() = runTest {
        val h = harness(this, bluetooth = BluetoothAvailability.PermissionDenied)

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(BluetoothAvailability.PermissionDenied, h.viewModel.state.value.bluetooth)
        assertEquals(0, h.scanner.scanCount)
    }

    @Test
    fun `権限が許可されたら検出を再開する`() = runTest {
        val h = harness(this, bluetooth = BluetoothAvailability.PermissionDenied)
        h.viewModel.start()
        advanceUntilIdle()
        assertEquals(0, h.scanner.scanCount)

        h.bluetooth.availability = BluetoothAvailability.Ready
        h.viewModel.onPermissionResult(granted = true)
        advanceUntilIdle()

        assertEquals(1, h.scanner.scanCount)
        assertEquals(BluetoothAvailability.Ready, h.viewModel.state.value.bluetooth)
    }

    @Test
    fun `起動時に実機から接続先を取得する`() = runTest {
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target(displayName = "PC"))),
        )
        val h = harness(this, repository = repository, now = { 4_000L })

        h.viewModel.start()
        advanceUntilIdle()

        val ready = h.viewModel.state.value.targets as TargetsUiState.Ready
        assertEquals(listOf("PC"), ready.snapshot.targets.map { it.displayName })
        assertEquals("取得時刻が画面に残ること", 4_000L, ready.snapshot.observedAt)
        assertEquals(1, repository.fetchCount)
    }

    @Test
    fun `取得に失敗したら古い一覧を残さず理由を表示する`() = runTest {
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target(displayName = "PC"))),
        )
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()
        assertTrue(h.viewModel.state.value.targets is TargetsUiState.Ready)

        // 次の取得は失敗する。古い一覧を「現在の状態」として残してはならない。
        repository.fetchResult = TargetListResult.Unavailable(FailureReason.Timeout)
        h.viewModel.refresh()
        advanceUntilIdle()

        assertEquals(
            TargetsUiState.Unavailable(FailureReason.Timeout),
            h.viewModel.state.value.targets,
        )
        assertFalse(
            "取得できていない一覧から切り替えられないこと",
            h.viewModel.state.value.canSwitch,
        )
    }

    @Test
    fun `通信失敗時は古い一覧の接続先を押せない`() = runTest {
        val connected = target(id = "AA:BB:CC:DD:EE:01", status = ConnectionStatus.CONNECTED)
        val repository = FakeTargetRepository(fetchResult = TargetListResult.Available(listOf(connected)))
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()
        assertTrue(h.viewModel.state.value.canSwitch)

        repository.fetchResult = TargetListResult.Unavailable(FailureReason.TargetListUnavailable)
        h.viewModel.refresh()
        advanceUntilIdle()

        // 一覧が消えているので、古い対象をタップしても何も起きない。
        h.viewModel.switchTo(connected)
        advanceUntilIdle()
        assertEquals(0, h.adapter.switchCalls)
        assertFalse(h.viewModel.state.value.hasTargets)
    }

    @Test
    fun `取得中はローディングにして古い一覧を見せない`() = runTest {
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target(displayName = "PC"))),
        )
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()

        // 取得を進めずに、開始直後の状態を見る。
        h.viewModel.refresh()
        assertEquals(TargetsUiState.Loading, h.viewModel.state.value.targets)
        assertFalse(h.viewModel.state.value.canSwitch)
        advanceUntilIdle()
    }

    @Test
    fun `切断中のイヤホンでは取得せず理由を表示する`() = runTest {
        val disconnected = device.copy(connection = ConnectionStatus.DISCONNECTED)
        val repository = FakeTargetRepository()
        val h = harness(this, devices = listOf(disconnected), repository = repository)
        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(
            TargetsUiState.Unavailable(FailureReason.EarbudsNotConnected),
            h.viewModel.state.value.targets,
        )
        assertEquals(0, repository.fetchCount)
        assertFalse(h.viewModel.state.value.canSwitch)
    }

    @Test
    fun `切断を検出したら一覧を出さず理由を表示する`() = runTest {
        val connected = target(id = "AA:BB:CC:DD:EE:01", status = ConnectionStatus.CONNECTED)
        val repository = FakeTargetRepository(fetchResult = TargetListResult.Available(listOf(connected)))
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()

        h.scanner.result =
            ScanResult.Found(listOf(device.copy(connection = ConnectionStatus.DISCONNECTED)))
        h.viewModel.refresh()
        advanceUntilIdle()

        assertEquals(
            TargetsUiState.Unavailable(FailureReason.EarbudsNotConnected),
            h.viewModel.state.value.targets,
        )
        assertFalse(h.viewModel.state.value.canSwitch)
    }

    @Test
    fun `取得に失敗したら理由を表示して再試行できる`() = runTest {
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Unavailable(FailureReason.TargetListUnavailable),
        )
        val h = harness(this, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(
            TargetsUiState.Unavailable(FailureReason.TargetListUnavailable),
            h.viewModel.state.value.targets,
        )

        // 再試行で復帰できること。
        repository.fetchResult = TargetListResult.Available(listOf(target()))
        h.viewModel.refresh()
        advanceUntilIdle()

        assertTrue(h.viewModel.state.value.targets is TargetsUiState.Ready)
        assertTrue(h.viewModel.state.value.canSwitch)
    }

    @Test
    fun `切り替え成功を確認できたら成功状態にする`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            switchResult = SwitchResult.Confirmed(target()),
            targetsAfterSwitch = TargetListResult.Available(
                listOf(target(status = ConnectionStatus.CONNECTED)),
            ),
        )
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, adapter = adapter, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.switchTo(target())
        advanceUntilIdle()

        val switch = h.viewModel.state.value.switch
        assertTrue(switch is SwitchUiState.Succeeded)
        assertEquals("Windows PC", (switch as SwitchUiState.Succeeded).targetName)
    }

    @Test
    fun `切り替えを確認できなければ失敗状態にする`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            switchResult = SwitchResult.Confirmed(target()),
            targetsAfterSwitch = TargetListResult.Available(
                listOf(target(status = ConnectionStatus.DISCONNECTED)),
            ),
        )
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, adapter = adapter, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.switchTo(target())
        advanceUntilIdle()

        val switch = h.viewModel.state.value.switch
        assertTrue(switch is SwitchUiState.Failed)
        assertEquals(
            FailureReason.SwitchUnconfirmed,
            (switch as SwitchUiState.Failed).reason,
        )
    }

    @Test
    fun `切り替え前に最新状態を取り直す`() = runTest {
        val targetA = target(id = "AA:AA:AA:AA:AA:01", displayName = "端末A")
        val repository = FakeTargetRepository(fetchResult = TargetListResult.Available(listOf(targetA)))
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()
        val afterStart = repository.fetchCount

        h.viewModel.switchTo(targetA)
        advanceUntilIdle()

        // 事前確認 + 切り替え後の再取得で2回以上取得する。
        assertTrue(
            "切り替えの前後で実機から取り直すこと（$afterStart 回 → ${repository.fetchCount} 回）",
            repository.fetchCount >= afterStart + 2,
        )
    }

    @Test
    fun `切り替え前の確認で対象が消えていたら送らない`() = runTest {
        val targetA = target(id = "AA:AA:AA:AA:AA:01", displayName = "端末A")
        val repository = FakeTargetRepository(fetchResult = TargetListResult.Available(listOf(targetA)))
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()

        // 表示後に外部端末が登録を消した状況。
        repository.fetchResult = TargetListResult.Available(
            listOf(target(id = "AA:AA:AA:AA:AA:02", displayName = "端末B")),
        )
        h.viewModel.switchTo(targetA)
        advanceUntilIdle()

        val switch = h.viewModel.state.value.switch
        assertTrue(switch is SwitchUiState.Failed)
        assertEquals(FailureReason.TargetNotFound, (switch as SwitchUiState.Failed).reason)
        assertEquals("消えた接続先へ切り替えを送らないこと", 0, h.adapter.switchCalls)
    }

    @Test
    fun `切り替え前の確認に失敗したら送らない`() = runTest {
        val targetA = target(id = "AA:AA:AA:AA:AA:01", displayName = "端末A")
        val repository = FakeTargetRepository(fetchResult = TargetListResult.Available(listOf(targetA)))
        val h = harness(this, repository = repository)
        h.viewModel.start()
        advanceUntilIdle()

        repository.fetchResult = TargetListResult.Unavailable(FailureReason.Timeout)
        h.viewModel.switchTo(targetA)
        advanceUntilIdle()

        val switch = h.viewModel.state.value.switch
        assertTrue(switch is SwitchUiState.Failed)
        assertEquals(FailureReason.Timeout, (switch as SwitchUiState.Failed).reason)
        assertEquals("確認できないまま切り替えを送らないこと", 0, h.adapter.switchCalls)
        assertFalse(
            "取得できない状態で切り替えを許可しないこと",
            h.viewModel.state.value.canSwitch,
        )
    }

    @Test
    fun `送信中は二重送信を受け付けない`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            switchResult = SwitchResult.Confirmed(target()),
            targetsAfterSwitch = TargetListResult.Available(
                listOf(target(status = ConnectionStatus.CONNECTED)),
            ),
        )
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, adapter = adapter, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()

        // コルーチンを進めずに連続で要求する。1回目は InFlight になる。
        h.viewModel.switchTo(target())
        h.viewModel.switchTo(target())
        h.viewModel.switchTo(target())
        advanceUntilIdle()

        assertEquals(1, adapter.switchCalls)
    }

    @Test
    fun `未対応機種では切り替えを受け付けない`() = runTest {
        val unsupported = earbuds(supportLevel = SupportLevel.UNKNOWN)
        val adapter = FakeMultipointAdapter(modelId = modelId)
        val h = harness(
            scope = this,
            devices = listOf(unsupported),
            adapter = adapter,
        )

        h.viewModel.start()
        advanceUntilIdle()

        assertFalse(h.viewModel.state.value.canSwitch)
        h.viewModel.switchTo(target())
        advanceUntilIdle()

        assertEquals(0, adapter.switchCalls)
        assertEquals(SwitchUiState.Idle, h.viewModel.state.value.switch)
    }

    @Test
    fun `一部対応機種でも切り替えは無効`() = runTest {
        val partial = earbuds(supportLevel = SupportLevel.PARTIAL)
        val h = harness(scope = this, devices = listOf(partial))

        h.viewModel.start()
        advanceUntilIdle()

        assertFalse(h.viewModel.state.value.canSwitch)
    }

    @Test
    fun `イヤホン未接続では切り替えを無効にする`() = runTest {
        val disconnected = earbuds(connection = ConnectionStatus.DISCONNECTED)
        val h = harness(scope = this, devices = listOf(disconnected))

        h.viewModel.start()
        advanceUntilIdle()

        assertFalse(h.viewModel.state.value.canSwitch)
    }

    @Test
    fun `切り替え結果を閉じると待機に戻る`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            switchResult = SwitchResult.Failed(FailureReason.Timeout),
        )
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, adapter = adapter, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.switchTo(target())
        advanceUntilIdle()
        assertTrue(h.viewModel.state.value.switch is SwitchUiState.Failed)

        h.viewModel.dismissSwitchResult()

        assertEquals(SwitchUiState.Idle, h.viewModel.state.value.switch)
    }

    @Test
    fun `タイムアウト後は再試行できる`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            switchResult = SwitchResult.Failed(FailureReason.Timeout),
        )
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, adapter = adapter, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.switchTo(target())
        advanceUntilIdle()
        assertTrue(h.viewModel.state.value.switch is SwitchUiState.Failed)

        // 失敗後は操作可能に戻っていること。
        assertTrue(h.viewModel.state.value.canSwitch)

        h.viewModel.switchTo(target())
        advanceUntilIdle()
        assertEquals(2, adapter.switchCalls)
    }

    @Test
    fun `イヤホン未検出でもクラッシュせず選択なしになる`() = runTest {
        val h = harness(this, devices = emptyList())

        h.viewModel.start()
        advanceUntilIdle()

        val state = h.viewModel.state.value
        assertTrue(state.devices.isEmpty())
        assertNull(state.selectedDevice)
        assertFalse(state.canSwitch)
    }

    @Test
    fun `機種を切り替えると接続先を読み直す`() = runTest {
        val other = earbuds(address = "11:22:33:44:55:66", displayName = "Space A40 2台目")
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, devices = listOf(device, other), repository = repository)

        h.viewModel.start()
        advanceUntilIdle()
        val afterStart = repository.fetchCount

        h.viewModel.selectDevice(other)
        advanceUntilIdle()

        assertTrue(repository.fetchCount > afterStart)
        assertEquals(other.address, h.viewModel.state.value.selectedDevice?.address)
    }

    @Test
    fun `選択した機種を保存する`() = runTest {
        val h = harness(this)

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(device.address, h.settings.lastSelectedAddress())
    }

    @Test
    fun `自動切り替えが無効なら切り替えない`() = runTest {
        val other = target(id = "AA:BB:CC:DD:EE:01", displayName = "Other")
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(
                listOf(target(status = ConnectionStatus.CONNECTED), other),
            ),
        )
        val h = harness(
            this,
            repository = repository,
            settings = InMemorySettings(
                priority = ConnectionPriority(listOf(other.id)),
            ),
        )

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(0, h.adapter.switchCalls)
        assertEquals(AutoSwitchStatus.Inactive, h.viewModel.state.value.autoSwitchStatus)
    }

    @Test
    fun `自動切り替えが有効で空きがあれば優先する端末へ切り替える`() = runTest {
        val other = target(id = "AA:BB:CC:DD:EE:01", displayName = "Other")
        val connected = target(id = "AA:BB:CC:DD:EE:02", displayName = "Connected", status = ConnectionStatus.CONNECTED)
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(connected, other)),
        )
        val h = harness(
            this,
            repository = repository,
            settings = InMemorySettings(
                priority = ConnectionPriority(listOf(other.id)),
                autoSwitch = AutoSwitchSettings(enabled = true),
            ),
            localDeviceId = { connected.id },
            audioActivity = AudioActivityMonitor { AudioActivity.Idle },
        )

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(1, h.adapter.switchCalls)
    }

    @Test
    fun `手動で切り替えた直後は自動切り替えを保留する`() = runTest {
        val other = target(id = "AA:BB:CC:DD:EE:01", displayName = "Other")
        val connected = target(id = "AA:BB:CC:DD:EE:02", displayName = "Connected", status = ConnectionStatus.CONNECTED)
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(connected, other)),
        )
        val h = harness(
            this,
            repository = repository,
            settings = InMemorySettings(
                priority = ConnectionPriority(listOf(other.id)),
                autoSwitch = AutoSwitchSettings(enabled = true),
            ),
        )
        h.viewModel.start()
        advanceUntilIdle()
        val callsAfterStart = h.adapter.switchCalls

        h.viewModel.switchTo(connected)
        advanceUntilIdle()

        assertEquals(callsAfterStart + 1, h.adapter.switchCalls)
        assertEquals(1, h.viewModel.state.value.priority.orderedTargetIds.size)
    }
    @Test
    fun `自動切り替えでは優先順位の低い端末を切断候補として渡す`() = runTest {
        val preferred = target(id = "AA:BB:CC:DD:EE:01", displayName = "Preferred")
        val other = target(id = "AA:BB:CC:DD:EE:02", displayName = "Other")
        val self = target(
            id = "AA:BB:CC:DD:EE:03",
            displayName = "ThisPC",
            status = ConnectionStatus.CONNECTED,
        )
        val lowPriority = target(
            id = "AA:BB:CC:DD:EE:04",
            displayName = "LowPriority",
            status = ConnectionStatus.CONNECTED,
        )
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(self, lowPriority, preferred, other)),
        )
        val h = harness(
            this,
            repository = repository,
            settings = InMemorySettings(
                priority = ConnectionPriority(listOf(preferred.id)),
                autoSwitch = AutoSwitchSettings(enabled = true),
            ),
            localDeviceId = { self.id },
            audioActivity = AudioActivityMonitor { AudioActivity.Idle },
        )

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(1, h.adapter.switchCalls)
        assertEquals(lowPriority.id, h.adapter.lastDisconnectCandidateId)
    }

    @Test
    fun `切り替え中に例外が起きても画面は失敗状態のまま動き続ける`() = runTest {
        val adapter = FakeMultipointAdapter(modelId = modelId, throwOnSwitch = true)
        val repository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(target())),
        )
        val h = harness(this, adapter = adapter, repository = repository)

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.switchTo(target())
        advanceUntilIdle()

        val switch = h.viewModel.state.value.switch
        assertTrue("例外で送信中のまま固まらないこと", switch is SwitchUiState.Failed)
        assertEquals(FailureReason.Unknown, (switch as SwitchUiState.Failed).reason)
    }
}





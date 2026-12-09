package com.tonbiattack.soundcoreswitch.presentation

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivityMonitor
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.Hotkey
import com.tonbiattack.soundcoreswitch.domain.model.HotkeyModifiers
import com.tonbiattack.soundcoreswitch.domain.model.SwitchPreset
import com.tonbiattack.soundcoreswitch.domain.model.SwitchUiState
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetSnapshot
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase
import com.tonbiattack.soundcoreswitch.testing.FakeBluetoothChecker
import com.tonbiattack.soundcoreswitch.testing.FakeMultipointAdapter
import com.tonbiattack.soundcoreswitch.testing.FakeRegistry
import com.tonbiattack.soundcoreswitch.testing.FakeScanner
import com.tonbiattack.soundcoreswitch.testing.FakeTargetRepository
import com.tonbiattack.soundcoreswitch.testing.InMemorySettings
import com.tonbiattack.soundcoreswitch.testing.earbuds
import com.tonbiattack.soundcoreswitch.testing.target
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ホットキーのプリセット（Issue #55）。
 *
 * 登録・変更・削除と、キーからの切り替えを検証する。
 * キー自体の登録は OS 依存なのでここでは扱わない（`GlobalHotkeyManager` の責務）。
 */
class AppViewModelPresetTest {

    private val modelId = "space-a40"
    private val device = earbuds()
    private val pc = target(id = "t1", displayName = "DELLTOWER", status = ConnectionStatus.CONNECTED)
    private val phone = target(id = "t2", displayName = "Pixel 10a")

    private class Harness(
        val viewModel: AppViewModel,
        val adapter: FakeMultipointAdapter,
        val settings: InMemorySettings,
        val repository: FakeTargetRepository,
    )

    private fun harness(
        scope: TestScope,
        adapter: FakeMultipointAdapter = FakeMultipointAdapter(
            modelId = modelId,
            targets = TargetListResult.Available(listOf(pc, phone)),
            switchResult = SwitchResult.Confirmed(phone),
            // 切り替え後の再取得では、対象が接続中として返る（確定確認のため）。
            targetsAfterSwitch = TargetListResult.Available(
                listOf(pc.copy(status = ConnectionStatus.DISCONNECTED), phone.copy(status = ConnectionStatus.CONNECTED)),
            ),
        ),
        repository: FakeTargetRepository = FakeTargetRepository(
            fetchResult = TargetListResult.Available(listOf(pc, phone)),
        ),
        settings: InMemorySettings = InMemorySettings(),
        onPresetsChanged: ((List<SwitchPreset>) -> Unit)? = null,
    ): Harness {
        val scanner = FakeScanner(com.tonbiattack.soundcoreswitch.domain.adapter.ScanResult.Found(listOf(device)))
        val checker = FakeBluetoothChecker(BluetoothAvailability.Ready)
        val viewModel = AppViewModel(
            scanner = scanner,
            targetRepository = repository,
            settings = settings,
            switchTarget = SwitchTargetUseCase(FakeRegistry(mapOf(modelId to adapter)), checker),
            bluetooth = checker,
            scope = scope,
            audioActivity = AudioActivityMonitor { AudioActivity.Idle },
            onPresetsChanged = onPresetsChanged,
        )
        return Harness(viewModel, adapter, settings, repository)
    }

    @Test
    fun `登録すると保存され、通知される`() = runTest {
        val notified = mutableListOf<List<SwitchPreset>>()
        val h = harness(this, onPresetsChanged = { notified += it })
        h.viewModel.start()
        advanceUntilIdle()

        val hotkey = Hotkey(HotkeyModifiers.CTRL or HotkeyModifiers.ALT, 0x31)
        h.viewModel.setPreset(pc.id, pc.displayName, hotkey)
        advanceUntilIdle()

        val preset = h.viewModel.state.value.presets.single()
        assertEquals(device.address, preset.earbudsAddress)
        assertEquals(pc.id, preset.targetId)
        assertEquals(hotkey, preset.hotkey)
        assertEquals(listOf(preset), h.settings.switchPresets())
        // 保存の後に通知される（通知時点で保存済み）。
        assertEquals(listOf(preset), notified.last())
    }

    @Test
    fun `同じ接続先の登録は1つにまとめる`() = runTest {
        val h = harness(this)
        h.viewModel.start()
        advanceUntilIdle()

        h.viewModel.setPreset(pc.id, pc.displayName, Hotkey(HotkeyModifiers.CTRL, 0x31))
        h.viewModel.setPreset(pc.id, pc.displayName, Hotkey(HotkeyModifiers.CTRL, 0x32))
        advanceUntilIdle()

        assertEquals(1, h.viewModel.state.value.presets.size)
        assertEquals(0x32, h.viewModel.state.value.presets.single().hotkey?.virtualKey)
    }

    @Test
    fun `削除すると保存からも消える`() = runTest {
        val h = harness(this)
        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.setPreset(pc.id, pc.displayName, Hotkey(HotkeyModifiers.CTRL, 0x31))
        advanceUntilIdle()
        val key = h.viewModel.state.value.presets.single().key

        h.viewModel.removePreset(key)
        advanceUntilIdle()

        assertTrue(h.viewModel.state.value.presets.isEmpty())
        assertTrue(h.settings.switchPresets().isEmpty())
    }

    @Test
    fun `起動時に保存済みプリセットを復元して通知する`() = runTest {
        val stored = SwitchPreset(
            earbudsAddress = device.address,
            earbudsName = device.displayName,
            targetId = pc.id,
            targetName = pc.displayName,
            hotkey = Hotkey(HotkeyModifiers.CTRL, 0x31),
        )
        val notified = mutableListOf<List<SwitchPreset>>()
        val h = harness(
            this,
            settings = InMemorySettings(presets = listOf(stored)),
            onPresetsChanged = { notified += it },
        )

        h.viewModel.start()
        advanceUntilIdle()

        assertEquals(listOf(stored), h.viewModel.state.value.presets)
        assertEquals(listOf(stored), notified.firstOrNull())
    }

    @Test
    fun `キーから切り替える`() = runTest {
        val h = harness(this)
        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.setPreset(phone.id, phone.displayName, Hotkey(HotkeyModifiers.CTRL, 0x31))
        advanceUntilIdle()
        val key = h.viewModel.state.value.presets.single().key

        h.viewModel.runPreset(key)
        advanceUntilIdle()

        assertEquals(1, h.adapter.switchCalls)
        assertTrue(h.viewModel.state.value.switch is SwitchUiState.Succeeded)
    }

    @Test
    fun `切り替え先が一覧に無ければ失敗として表示する`() = runTest {
        val h = harness(this, repository = FakeTargetRepository())
        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.setPreset(phone.id, phone.displayName, Hotkey(HotkeyModifiers.CTRL, 0x31))
        advanceUntilIdle()
        val key = h.viewModel.state.value.presets.single().key
        // キーを押した時点で、接続先が消えている。
        h.repository.fetchResult = TargetListResult.Available(emptyList())

        h.viewModel.runPreset(key)
        advanceUntilIdle()

        val outcome = h.viewModel.state.value.switch
        assertTrue(outcome is SwitchUiState.Failed)
        assertEquals(FailureReason.TargetNotFound, (outcome as SwitchUiState.Failed).reason)
        assertEquals(0, h.adapter.switchCalls)
    }
}





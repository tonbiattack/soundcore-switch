package com.tonbiattack.soundcoreswitch.presentation

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.adapter.ScanResult
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.SwitchUiState
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.usecase.DisconnectTargetUseCase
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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 接続先ごとの接続・切断の切り替えを検証する。
 *
 * 純正アプリと同じく、一覧の各行のチェックで接続・切断できるようにした。
 * 「切断したつもり」で終わらせないため、切断後も一覧を取り直して確認する。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelDisconnectTest {

    private val modelId = "space-a40"
    private val device = earbuds()
    private val connected = target(
        id = "AA:BB:CC:DD:EE:FF",
        status = ConnectionStatus.CONNECTED,
    )

    private class Harness(
        val viewModel: AppViewModel,
        val adapter: FakeMultipointAdapter,
        val repository: FakeTargetRepository,
    )

    private fun harness(
        scope: TestScope,
        adapter: FakeMultipointAdapter,
        repository: FakeTargetRepository,
        withDisconnectUseCase: Boolean = true,
    ): Harness {
        val checker = FakeBluetoothChecker(BluetoothAvailability.Ready)
        val registry = FakeRegistry(mapOf(modelId to adapter))
        val viewModel = AppViewModel(
            scanner = FakeScanner(ScanResult.Found(listOf(device))),
            targetRepository = repository,
            settings = InMemorySettings(),
            switchTarget = SwitchTargetUseCase(registry, checker),
            disconnectTarget = if (withDisconnectUseCase) {
                DisconnectTargetUseCase(registry, checker)
            } else {
                null
            },
            bluetooth = checker,
            scope = scope,
        )
        return Harness(viewModel, adapter, repository)
    }

    @Test
    fun `チェックを外すと切断し、再取得で切断中を確認して完了する`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            disconnectResult = SwitchResult.Confirmed(connected),
            targetsAfterDisconnect = TargetListResult.Available(
                listOf(connected.copy(status = ConnectionStatus.DISCONNECTED)),
            ),
        )
        val h = harness(
            scope = this,
            adapter = adapter,
            repository = FakeTargetRepository(
                fetchResult = TargetListResult.Available(listOf(connected)),
            ),
        )

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.setTargetConnected(connected, connected = false)
        advanceUntilIdle()

        assertEquals(1, adapter.disconnectCalls)
        val state = h.viewModel.state.value.switch
        assertTrue(state is SwitchUiState.Disconnected)
        assertEquals("Windows PC", (state as SwitchUiState.Disconnected).targetName)
    }

    @Test
    fun `切断を確認できなければ成功として表示しない`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            disconnectResult = SwitchResult.Confirmed(connected),
            targetsAfterDisconnect = TargetListResult.Available(
                listOf(connected), // まだ接続中のまま。
            ),
        )
        val h = harness(
            scope = this,
            adapter = adapter,
            repository = FakeTargetRepository(
                fetchResult = TargetListResult.Available(listOf(connected)),
            ),
        )

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.setTargetConnected(connected, connected = false)
        advanceUntilIdle()

        assertEquals(
            SwitchUiState.Failed("Windows PC", FailureReason.DisconnectUnconfirmed),
            h.viewModel.state.value.switch,
        )
    }

    @Test
    fun `チェックを入れると接続へ切り替える`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            switchResult = SwitchResult.Confirmed(connected),
            targetsAfterSwitch = TargetListResult.Available(listOf(connected)),
        )
        val h = harness(
            scope = this,
            adapter = adapter,
            repository = FakeTargetRepository(
                fetchResult = TargetListResult.Available(listOf(connected)),
            ),
        )

        h.viewModel.start()
        advanceUntilIdle()
        h.viewModel.setTargetConnected(connected, connected = true)
        advanceUntilIdle()

        assertEquals(1, adapter.switchCalls)
        assertTrue(h.viewModel.state.value.switch is SwitchUiState.Succeeded)
    }
}

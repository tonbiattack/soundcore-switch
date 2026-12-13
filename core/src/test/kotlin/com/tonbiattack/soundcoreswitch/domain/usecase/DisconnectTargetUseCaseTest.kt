package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.SupportLevel
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.testing.FakeBluetoothChecker
import com.tonbiattack.soundcoreswitch.testing.FakeMultipointAdapter
import com.tonbiattack.soundcoreswitch.testing.FakeRegistry
import com.tonbiattack.soundcoreswitch.testing.earbuds
import com.tonbiattack.soundcoreswitch.testing.target
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 接続先ごとの切断の確定ロジックを検証する。
 *
 * 切り替えと同じく「要求を送れたこと」を成功とみなさない。
 * 切断後の一覧にまだ接続中として現れたら失敗にする。
 */
class DisconnectTargetUseCaseTest {

    private val modelId = "space-a40"
    private val mac = "AA:BB:CC:DD:EE:FF"

    private fun useCase(
        adapter: FakeMultipointAdapter,
        bluetooth: BluetoothAvailability = BluetoothAvailability.Ready,
    ) = DisconnectTargetUseCase(
        registry = FakeRegistry(mapOf(modelId to adapter)),
        bluetooth = FakeBluetoothChecker(bluetooth),
    )

    @Test
    fun `再取得で切断中を確認できたときだけ成功する`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            disconnectResult = SwitchResult.Confirmed(target()),
            targetsAfterDisconnect = TargetListResult.Available(
                listOf(target(id = mac, status = ConnectionStatus.DISCONNECTED)),
            ),
        )

        val result = useCase(adapter).execute(earbuds(), mac)

        assertTrue(result is SwitchResult.Confirmed)
        assertEquals(1, adapter.disconnectCalls)
        assertEquals(mac, adapter.lastDisconnectTargetId)
    }

    @Test
    fun `再取得でまだ接続中なら成功にしない`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            disconnectResult = SwitchResult.Confirmed(target()),
            targetsAfterDisconnect = TargetListResult.Available(
                listOf(target(id = mac, status = ConnectionStatus.CONNECTED)),
            ),
        )

        val result = useCase(adapter).execute(earbuds(), mac)

        assertEquals(SwitchResult.Failed(FailureReason.DisconnectUnconfirmed), result)
    }

    @Test
    fun `再取得で対象が見つからなければ成功にしない`() = runTest {
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            disconnectResult = SwitchResult.Confirmed(target()),
            targetsAfterDisconnect = TargetListResult.Available(
                listOf(target(id = "11:22:33:44:55:66", status = ConnectionStatus.CONNECTED)),
            ),
        )

        val result = useCase(adapter).execute(earbuds(), mac)

        assertEquals(SwitchResult.Failed(FailureReason.TargetNotFound), result)
    }

    @Test
    fun `再取得できなくても切断要求が成功していれば成功とする`() = runTest {
        // 自分自身の接続を切った直後は、そもそも一覧を取得できない。
        val adapter = FakeMultipointAdapter(
            modelId = modelId,
            disconnectResult = SwitchResult.Confirmed(target()),
            targetsAfterDisconnect = TargetListResult.Unavailable(
                FailureReason.TargetListUnavailable,
            ),
        )

        val result = useCase(adapter).execute(earbuds(), mac)

        assertTrue(result is SwitchResult.Confirmed)
    }

    @Test
    fun `切断中のイヤホンには要求を送らない`() = runTest {
        val adapter = FakeMultipointAdapter(modelId = modelId)

        val result = useCase(adapter).execute(
            earbuds(connection = ConnectionStatus.DISCONNECTED),
            "t1",
        )

        assertEquals(SwitchResult.Failed(FailureReason.EarbudsNotConnected), result)
        assertEquals(0, adapter.disconnectCalls)
    }

    @Test
    fun `未対応機種では要求を送らない`() = runTest {
        val adapter = FakeMultipointAdapter(modelId = modelId)

        val result = useCase(adapter).execute(
            earbuds(supportLevel = SupportLevel.UNKNOWN),
            "t1",
        )

        assertEquals(SwitchResult.Failed(FailureReason.UnsupportedModel), result)
        assertEquals(0, adapter.disconnectCalls)
    }

    @Test
    fun `Bluetooth がオフなら要求を送らない`() = runTest {
        val adapter = FakeMultipointAdapter(modelId = modelId)

        val result = useCase(adapter, BluetoothAvailability.Off).execute(earbuds(), "t1")

        assertEquals(SwitchResult.Failed(FailureReason.BluetoothOff), result)
        assertEquals(0, adapter.disconnectCalls)
    }
}

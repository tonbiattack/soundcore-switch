package com.tonbiattack.soundcoreswitch.adapter

import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.protocol.CommandChannel
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreProtocol
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreSession
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreTransport
import com.tonbiattack.soundcoreswitch.testing.earbuds
import com.tonbiattack.soundcoreswitch.testing.target
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1回の切り替えの間、接続を使い回すことを検証する。
 *
 * 実機では接続の確立に時間がかかり、コマンドごとに開き直すと切り替えが遅くなる
 * （`docs/RESEARCH.md` §9）。使い回せないときは従来の1コマンド1接続に戻る。
 */
class SessionReuseTest {

    private val device = earbuds(
        address = "F0:00:00:00:00:01",
        displayName = "Liberty 4 NC",
        modelId = "liberty-4-nc",
    )

    /** 接続先一覧の応答を返すセッション。送られたコマンドを記録する。 */
    private class RecordingSession(
        var devices: List<Pair<String, Boolean>>,
    ) : SoundcoreSession {
        val sentCommands = mutableListOf<Int>()
        var closed = false

        override suspend fun exchange(
            packet: ByteArray,
            expectedCommand: Int?,
            timeoutMillis: Long,
        ): List<ByteArray> {
            val command = ((packet[5].toInt() and 0xFF) shl 8) or (packet[6].toInt() and 0xFF)
            sentCommands += command
            val body = packet.copyOfRange(9, packet.size - 1)
            if (command == commandCode(SoundcoreProtocol.Cmd.CONNECT_DEVICE) && body.size >= 6) {
                val targetMac = SoundcoreProtocol.formatMac(body, 0)
                devices = devices.map { (mac, connected) ->
                    mac to if (mac.equals(targetMac, ignoreCase = true)) true else connected
                }
            }
            return if (command == SoundcoreProtocol.Rsp.DUAL_DEVICES) {
                listOf(deviceListFrame(devices))
            } else {
                emptyList()
            }
        }

        override fun close() {
            closed = true
        }

        private fun commandCode(cmd: ByteArray): Int =
            ((cmd[0].toInt() and 0xFF) shl 8) or (cmd[1].toInt() and 0xFF)
    }

    /**
     * セッションを提供するトランスポート。
     *
     * @param supportsSession false ならセッションを開けない（Android などの代用）。
     */
    private class SessionTransport(
        private val supportsSession: Boolean,
        devices: List<Pair<String, Boolean>>,
    ) : SoundcoreTransport {
        var openSessionCalls = 0
        var exchangeCalls = 0
        var lastSession: RecordingSession? = null
        private var devices: List<Pair<String, Boolean>> = devices

        override suspend fun exchange(
            mac: String,
            modelCode: String,
            packet: ByteArray,
            expectedCommand: Int?,
            timeoutMillis: Long,
        ): List<ByteArray> {
            exchangeCalls++
            val command = ((packet[5].toInt() and 0xFF) shl 8) or (packet[6].toInt() and 0xFF)
            val body = packet.copyOfRange(9, packet.size - 1)
            if (command == CONNECT_DEVICE && body.size >= 6) {
                val targetMac = SoundcoreProtocol.formatMac(body, 0)
                devices = devices.map { (entryMac, connected) ->
                    entryMac to if (entryMac.equals(targetMac, ignoreCase = true)) true else connected
                }
            }
            return if (command == SoundcoreProtocol.Rsp.DUAL_DEVICES) {
                listOf(deviceListFrame(devices))
            } else {
                emptyList()
            }
        }

        override suspend fun openSession(
            mac: String,
            modelCode: String,
        ): SoundcoreSession? {
            openSessionCalls++
            if (!supportsSession) return null
            return RecordingSession(devices).also { lastSession = it }
        }
    }

    @Test
    fun `セッションが使えるときは接続を1回だけ開いて使い回す`() = runTest {
        val transport = SessionTransport(
            supportsSession = true,
            devices = listOf("AA:BB:CC:DD:EE:01" to true, "AA:BB:CC:DD:EE:02" to false),
        )
        val adapter = SoundcoreMultipointAdapter(transport)

        val result = adapter.switchTo(device, target(id = "AA:BB:CC:DD:EE:02"))

        assertTrue("切り替えが成立すること: $result", result is SwitchResult.Confirmed)
        assertEquals("セッションを開くのは1回だけ", 1, transport.openSessionCalls)
        assertEquals("セッション外で開き直さない", 0, transport.exchangeCalls)
        val session = requireNotNull(transport.lastSession)
        assertTrue("複数のコマンドを同じセッションで送る", session.sentCommands.size >= 2)
        assertTrue("使い終わったら閉じる", session.closed)
    }

    @Test
    fun `セッションを開けないときは1コマンド1接続で動く`() = runTest {
        val transport = SessionTransport(
            supportsSession = false,
            devices = listOf("AA:BB:CC:DD:EE:01" to true, "AA:BB:CC:DD:EE:02" to false),
        )
        val adapter = SoundcoreMultipointAdapter(transport)

        val result = adapter.switchTo(device, target(id = "AA:BB:CC:DD:EE:02"))

        assertTrue("切り替えが成立すること: $result", result is SwitchResult.Confirmed)
        assertEquals("セッションは1回試して諦める", 1, transport.openSessionCalls)
        assertTrue("コマンドごとに接続する", transport.exchangeCalls >= 2)
    }

    private companion object {
        /** CONNECT_DEVICE のコマンド番号（先頭2バイト）。 */
        val CONNECT_DEVICE: Int = ((SoundcoreProtocol.Cmd.CONNECT_DEVICE[0].toInt() and 0xFF) shl 8) or
            (SoundcoreProtocol.Cmd.CONNECT_DEVICE[1].toInt() and 0xFF)

        /** 接続先一覧の応答フレームを組み立てる。1パケットに全件を入れる。 */
        fun deviceListFrame(entries: List<Pair<String, Boolean>>): ByteArray {
            val body = mutableListOf<Byte>()
            body += 1.toByte() // total
            body += 1.toByte() // index
            entries.forEach { (mac, connected) ->
                // 名前は空（32 バイト固定）。表示名の検証はここでは行わない。
                body += (8 + 32).toByte()
                body += if (connected) 1.toByte() else 0.toByte()
                body += SoundcoreProtocol.parseMac(mac).toList()
                body += ByteArray(32).toList()
            }

            val bodyArray = body.toByteArray()
            val total = SoundcoreProtocol.HEADER_LEN + bodyArray.size + 1
            val frame = mutableListOf<Byte>()
            frame += SoundcoreProtocol.DIRECTION_DEVICE_TO_HOST.toList()
            frame += 0x0B.toByte()
            frame += 0x01.toByte()
            frame += (total and 0xFF).toByte()
            frame += ((total shr 8) and 0xFF).toByte()
            frame += bodyArray.toList()
            frame += SoundcoreProtocol.checksum(frame.toByteArray())
            return frame.toByteArray()
        }
    }
}


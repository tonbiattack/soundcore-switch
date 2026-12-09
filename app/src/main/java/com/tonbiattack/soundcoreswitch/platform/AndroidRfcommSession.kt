package com.tonbiattack.soundcoreswitch.platform

import android.annotation.SuppressLint
import android.bluetooth.BluetoothSocket
import android.util.Log
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreProtocol
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreSession
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreTransportException
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * [BluetoothSocket] を開いたまま複数のコマンドを送るセッション（Issue #52）。
 *
 * Windows 側の `WindowsRfcommSession` と同じ考え方で、受信バッファと
 * 「取り出し済みのフレーム数」を持ち越す。前のコマンドの応答が遅れて届いても、
 * 次のコマンドの応答と取り違えない（`docs/RESEARCH.md` §9.2）。
 *
 * **受信の打ち切り**: [BluetoothSocket] の読み取りはブロッキングで、コルーチンの
 * キャンセルでは中断できない。既存の1コマンド1接続と同じく、待ち時間を見張る
 * コルーチンからソケットを閉じて [IOException] で戻す。**閉じたセッションは
 * 以後使えない**ため、タイムアウト後の再送は新しいセッションで行う。
 *
 * 権限は呼び出し前に確認済みであること（[AndroidSoundcoreTransport] の KDoc 参照）。
 * MAC アドレスはログに出さない。
 */
@SuppressLint("MissingPermission")
internal class AndroidRfcommSession(
    private val socket: BluetoothSocket,
) : SoundcoreSession {

    private val accumulator = ByteArrayOutputStream()

    /** これまでに [accumulator] から取り出したフレーム数。 */
    private var processedFrames = 0

    private var closed = false

    override suspend fun exchange(
        packet: ByteArray,
        expectedCommand: Int?,
        timeoutMillis: Long,
    ): List<ByteArray> {
        if (closed) throw SoundcoreTransportException("接続は既に閉じています")
        try {
            val output = socket.outputStream
            output.write(packet)
            output.flush()
        } catch (e: IOException) {
            throw SoundcoreTransportException("コマンドを送信できません", e)
        }
        return receiveFrames(expectedCommand, timeoutMillis)
    }

    /**
     * 応答フレームを集める。
     *
     * @param expectedCommand 待つ応答のコマンドコード。null なら最初のフレームで打ち切る。
     * @param timeoutMillis 応答を待つ最大時間。
     */
    private suspend fun receiveFrames(
        expectedCommand: Int?,
        timeoutMillis: Long,
    ): List<ByteArray> = coroutineScope {
        val waitMillis = if (expectedCommand == null) {
            minOf(timeoutMillis, FIRE_AND_FORGET_GRACE_MILLIS)
        } else {
            timeoutMillis
        }

        // 待ち時間を超えたらソケットを閉じて read を IOException で戻す。
        val watchdog = launch {
            delay(waitMillis)
            close()
        }

        val received = mutableListOf<ByteArray>()
        try {
            val input = socket.inputStream
            val buffer = ByteArray(READ_BUFFER_SIZE)
            while (true) {
                val read = try {
                    input.read(buffer)
                } catch (e: IOException) {
                    // タイムアウトで閉じた、または相手から切断された。
                    break
                }
                if (read < 0) break
                if (read == 0) continue

                accumulator.write(buffer, 0, read)
                if (accumulator.size() > MAX_ACCUMULATED_BYTES) break

                // バッファは先頭から再解析する。既に取り出したぶんは件数で読み飛ばす。
                val frames = SoundcoreProtocol.extractFrames(accumulator.toByteArray())
                for (frame in frames.drop(processedFrames)) {
                    if (expectedCommand == null ||
                        SoundcoreProtocol.commandOf(frame) == expectedCommand
                    ) {
                        received += frame
                    }
                }
                processedFrames = frames.size

                if (isSatisfied(received, expectedCommand)) break
            }
        } finally {
            watchdog.cancel()
        }

        if (expectedCommand != null && received.isEmpty()) {
            throw SoundcoreTransportException("応答が時間内に返りませんでした")
        }
        Log.d(TAG, "受信フレーム ${received.size} 件（セッション）")
        received.toList()
    }

    /** これ以上待つ必要があるか。 */
    private fun isSatisfied(received: List<ByteArray>, expectedCommand: Int?): Boolean {
        if (received.isEmpty()) return false
        if (expectedCommand != SoundcoreProtocol.Rsp.DUAL_DEVICES) return true

        val chunks = received.map {
            SoundcoreProtocol.decodeDeviceList(SoundcoreProtocol.bodyOf(it))
        }
        val total = chunks.first().total
        // 総数が読めない応答は分割されていないとみなす。
        if (total <= 0) return true
        return chunks.map { it.index }.toSet().size >= total
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket.close() }
    }

    private companion object {
        const val TAG = "SoundcoreSession"

        /** 受信バッファのサイズ。1フレームは最大でも数百バイト。 */
        const val READ_BUFFER_SIZE = 1024

        /** 応答を待たないコマンドで受信する猶予。 */
        const val FIRE_AND_FORGET_GRACE_MILLIS = 1_500L

        /** 溜め込みすぎないための上限。壊れた応答で無限に伸びるのを防ぐ。 */
        const val MAX_ACCUMULATED_BYTES = 64 * 1024
    }
}

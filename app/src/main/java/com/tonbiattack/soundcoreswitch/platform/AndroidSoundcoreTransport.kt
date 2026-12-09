package com.tonbiattack.soundcoreswitch.platform

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreSession
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreTransport
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreTransportException
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreUuids
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android の [BluetoothSocket] で RFCOMM 接続するトランスポート。
 *
 * 実機（Liberty 4 NC / A3947）で確認した接続方法に従う（`docs/RESEARCH.md` §3.1）。
 * - **ベンダー固有 UUID** に接続する。標準 SPP UUID (`00001101-...`) では別のプロトコルが
 *   返り、目的のコマンドは使えない。
 * - ペアリング済みを前提とするため、安全な接続
 *   （[android.bluetooth.BluetoothDevice.createRfcommSocketToServiceRecord]）を使う。
 *   非安全な接続（`createInsecureRfcommSocketToServiceRecord`）は使わない。
 * - 接続前に [BluetoothAdapter.cancelDiscovery] を呼ぶ。発見中は接続が遅くなる、または失敗する。
 *
 * 1回の操作の間は接続を使い回す（[openSession]）。コマンドごとに接続を開き直すと、
 * 接続の確立に毎回時間がかかる（`docs/RESEARCH.md` §9.3、Issue #52）。
 * セッションを開けなかった場合は [exchange] が1コマンド1接続で動く。
 *
 * **権限**: 呼び出し前に `BLUETOOTH_CONNECT` が許可されていることを確認済みであること。
 * 確認は [com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailabilityChecker]
 * （[AndroidBluetoothAvailabilityChecker]）と
 * [com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase] が行う。
 * 本クラスは権限を確認しないため、Lint の `MissingPermission` を抑制している。
 *
 * **ログ**: MAC アドレスは出力しない（仕様書 §6「通信ログには秘密情報を記録しない」）。
 *
 * @param context アプリケーションコンテキスト。Activity を渡すとリークする。
 */
class AndroidSoundcoreTransport(
    private val context: Context,
) : SoundcoreTransport {

    override suspend fun exchange(
        mac: String,
        modelCode: String,
        packet: ByteArray,
        expectedCommand: Int?,
        timeoutMillis: Long,
    ): List<ByteArray> = withContext(Dispatchers.IO) {
        var session: AndroidRfcommSession? = null
        try {
            session = AndroidRfcommSession(openSocket(mac, modelCode))
            session.exchange(packet, expectedCommand, timeoutMillis)
        } catch (e: CancellationException) {
            // コルーチンのキャンセルは失敗理由に変換せず、そのまま伝播させる。
            throw e
        } catch (e: SoundcoreTransportException) {
            throw e
        } catch (e: Exception) {
            // 例外メッセージに MAC アドレスや内部情報を混ぜない。
            throw SoundcoreTransportException("RFCOMM 通信に失敗しました", e)
        } finally {
            // 受信を止めるためにも必ず閉じる。閉じ忘れると読み取りが残り続ける。
            session?.close()
        }
    }

    /**
     * 接続を使い回すセッションを開く。
     *
     * @return 開いたセッション。接続できなければ null（呼び出し側は1コマンド1接続へ戻る）。
     */
    override suspend fun openSession(
        mac: String,
        modelCode: String,
    ): SoundcoreSession? = withContext(Dispatchers.IO) {
        try {
            AndroidRfcommSession(openSocket(mac, modelCode))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 開けなかった理由は握りつぶす。呼び出し側は従来方式で再試行する。
            null
        }
    }

    // 権限は呼び出し前に確認済み（クラス KDoc 参照）。Lint はその関連を追えないため抑制する。
    @SuppressLint("MissingPermission")
    private fun openSocket(mac: String, modelCode: String): BluetoothSocket {
        val adapter = bluetoothAdapter()
        val device = try {
            adapter.getRemoteDevice(mac)
        } catch (e: IllegalArgumentException) {
            throw SoundcoreTransportException("MAC アドレスの形式が不正です", e)
        }
        val uuid = vendorUuidOf(modelCode)

        // 発見中は接続が遅くなる、または失敗するため必ず止める。
        // cancelDiscovery は Android 12 以降 BLUETOOTH_SCAN を要求するが、未許可でも
        // 接続自体は続行できるため、失敗は無視する（本アプリは位置情報目的で使わない）。
        runCatching { adapter.cancelDiscovery() }

        val socket = try {
            device.createRfcommSocketToServiceRecord(uuid)
        } catch (e: IOException) {
            throw SoundcoreTransportException("RFCOMM ソケットを作成できません", e)
        }

        try {
            socket.connect()
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw SoundcoreTransportException("RFCOMM 接続に失敗しました", e)
        }
        return socket
    }

    /** Bluetooth アダプタを取得する。無ければ失敗として扱う。 */
    private fun bluetoothAdapter(): BluetoothAdapter {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
            ?: throw SoundcoreTransportException("Bluetooth を利用できません")
    }

    /** 機種コードからベンダー UUID を組み立てる。 */
    private fun vendorUuidOf(modelCode: String): UUID = try {
        UUID.fromString(SoundcoreUuids.vendorUuid(modelCode))
    } catch (e: IllegalArgumentException) {
        throw SoundcoreTransportException("ベンダー UUID を組み立てられません", e)
    }
}

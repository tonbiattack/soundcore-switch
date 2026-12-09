package com.tonbiattack.soundcoreswitch.protocol

/**
 * 1回の操作の間、同じ接続でコマンドを送るためのチャネル。
 *
 * セッションが使えない場合は「1コマンド1接続」の実装を渡す。呼び出し側はどちらでも
 * 同じように使える。
 */
fun interface CommandChannel {

    /**
     * コマンドを送り、応答フレームを返す。
     *
     * @param packet 送信するパケット。
     * @param expectedCommand 待つ応答のコマンドコード。null なら任意の応答を待つ。
     * @param timeoutMillis 応答を待つ最大時間。
     * @return 今回の送信で受信したフレーム。応答が無ければ空。
     */
    suspend fun exchange(
        packet: ByteArray,
        expectedCommand: Int?,
        timeoutMillis: Long,
    ): List<ByteArray>
}

/**
 * 接続を開いたまま複数のコマンドを送れるセッション。
 *
 * **1回の操作の中だけで使う。** 使い終わったら必ず [close] する。
 * コマンドをまたいで受信バッファを持ち越すため、前のコマンドの応答が遅れて
 * 届いても、次のコマンドの応答と取り違えないようにするのは実装の責任である。
 */
interface SoundcoreSession : CommandChannel, AutoCloseable {

    /** 接続を閉じる。二重に呼んでも失敗しないこと。 */
    override fun close()
}

/**
 * Soundcore プロトコルのトランスポート。
 *
 * RFCOMM ソケットの実装だけがプラットフォーム依存になる。
 * Android は `BluetoothSocket`、Windows は Winsock の `AF_BTH` を使う。
 *
 * 実装はベンダー固有 UUID に接続すること。標準 SPP UUID では別のプロトコルが
 * 返り、目的のコマンドは使えない（`docs/RESEARCH.md` §3.1）。
 */
interface SoundcoreTransport {

    /**
     * 接続してコマンドを送り、応答フレームを返す。
     *
     * 接続先一覧は複数パケットに分かれるため、[SoundcoreProtocol.Rsp.DUAL_DEVICES] の
     * 応答が揃うまで待つ実装が望ましい。
     *
     * @param mac イヤホンの MAC アドレス（`AA:BB:CC:DD:EE:FF`）。
     * @param modelCode 機種コード4桁（例: `3947`）。ベンダー UUID の末尾に使う。
     * @param packet 送信するパケット。
     * @param expectedCommand 待つ応答のコマンドコード。null なら任意の応答を待つ。
     * @param timeoutMillis 応答を待つ最大時間。
     * @return 受信したフレーム。応答が無ければ空。
     */
    suspend fun exchange(
        mac: String,
        modelCode: String,
        packet: ByteArray,
        expectedCommand: Int?,
        timeoutMillis: Long,
    ): List<ByteArray>

    /**
     * 接続を使い回すセッションを開く。
     *
     * 使い回しに対応していない実装、または接続を開けなかった場合は null を返す。
     * その場合、呼び出し側は [exchange] による1コマンド1接続に戻る。
     *
     * 既定実装は null（使い回さない）。ソケットを持ち越せる実装だけが上書きする。
     *
     * @return 開いたセッション。開けなければ null。
     */
    suspend fun openSession(mac: String, modelCode: String): SoundcoreSession? = null
}

/** トランスポートが失敗したことを表す。 */
class SoundcoreTransportException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

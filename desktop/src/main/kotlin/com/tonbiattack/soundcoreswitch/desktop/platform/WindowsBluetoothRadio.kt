package com.tonbiattack.soundcoreswitch.desktop.platform

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT

/**
 * Windows のローカル Bluetooth ラジオ（この PC のアダプタ）の情報を取得する。
 *
 * 接続上限に達しているとき、**この PC 自身を切断対象にしない**ために
 * ローカルのアドレスが要る。Win32 の `BluetoothGetRadioInfo` は公開 API で、
 * アダプタのアドレスと名前を返す。
 *
 * 以前はレジストリの
 * `HKLM\SYSTEM\CurrentControlSet\Control\Class\{e0cbf06c-...}\{00000000-...}\BluetoothAddress`
 * を読んでいたが、**この値が存在しない環境がある**（2026-12-03 に DellTower /
 * MediaTek Bluetooth Adapter で確認）。取得できないと「操作元を特定できない」
 * 状態になり、接続を空けるために**この PC 自身を切断してしまう**。
 * そのため Win32 から取る。
 *
 * 取得に失敗しても例外は投げない（null を返す）。呼び出し側は
 * 「操作元を特定できない」として切り替えを中止する（誤切断より安全）。
 */
internal object WindowsBluetoothRadio {

    /** 全ゼロのアドレス。未設定のラジオが返すことがあるため無効値として扱う。 */
    private const val ZERO_ADDRESS = "00:00:00:00:00:00"

    /**
     * この PC の Bluetooth アドレス（`AA:BB:CC:DD:EE:FF`）。
     *
     * 取得できなければ null。
     */
    fun localAddress(): String? = readRadioInfo { info ->
        info.address.toCanonicalString().takeIf { it != ZERO_ADDRESS }
    }

    /**
     * この PC の Bluetooth 名（ラジオが名乗っている名前）。
     *
     * 取得できなければ null。アドレスを取得できない場合の照合に使う。
     */
    fun localName(): String? = readRadioInfo { info ->
        info.name().trim().takeIf { it.isNotEmpty() }
    }

    /**
     * 最初に見つかったラジオの情報を読む。
     *
     * ラジオが無い・オフ・API が失敗した場合は null。
     * ハンドルは必ず閉じる（呼ぶたびに開くため、閉じないとリークする）。
     */
    private fun <T> readRadioInfo(block: (BluetoothRadioInfo) -> T?): T? = runCatching {
        val params = BluetoothFindRadioParams()
        // 第2引数は `HANDLE*`（出力）。ハンドル1つぶんの領域を渡す。
        val radio = Memory(Native.POINTER_SIZE.toLong())
        val find = BthProps.INSTANCE.BluetoothFindFirstRadio(params, radio)
            ?: return@runCatching null
        try {
            val handle = radio.getPointer(0) ?: return@runCatching null
            try {
                val info = BluetoothRadioInfo()
                if (BthProps.INSTANCE.BluetoothGetRadioInfo(handle, info) != 0) {
                    return@runCatching null
                }
                block(info)
            } finally {
                // ラジオのハンドルは呼び出し側が閉じる（Find のハンドルとは別物）。
                Kernel32.INSTANCE.CloseHandle(WinNT.HANDLE(handle))
            }
        } finally {
            BthProps.INSTANCE.BluetoothFindRadioClose(find)
        }
    }.getOrNull()
}

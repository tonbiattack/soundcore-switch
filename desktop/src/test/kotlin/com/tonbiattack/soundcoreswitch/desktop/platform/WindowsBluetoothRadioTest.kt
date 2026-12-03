package com.tonbiattack.soundcoreswitch.desktop.platform

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ローカル Bluetooth ラジオの情報取得を確認する。
 *
 * 実機の Bluetooth アダプタに依存するため、結果は環境によって変わる。
 * ここでは「例外を投げない」「取得できた場合は MAC の形式になっている」ことを確認する。
 */
class WindowsBluetoothRadioTest {

    /** `AA:BB:CC:DD:EE:FF` の形式。 */
    private val macPattern = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

    @Test
    fun `ローカルアドレスは取得できても例外を投げない`() {
        val address = WindowsBluetoothRadio.localAddress()
        println("localAddress => $address")

        if (address != null) {
            assertTrue("MAC の形式になっていない: $address", macPattern.matches(address))
            assertTrue(
                "全ゼロのアドレスを有効値として返している",
                address != "00:00:00:00:00:00",
            )
        }
    }

    @Test
    fun `ローカル名は取得できても例外を投げない`() {
        val name = WindowsBluetoothRadio.localName()
        println("localName => $name")

        if (name != null) {
            assertTrue("空の名前を返している", name.isNotBlank())
        }
    }
}

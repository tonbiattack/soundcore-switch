package com.tonbiattack.soundcoreswitch.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ホットキーの表記とプリセットの保存形式（Issue #55）。
 */
class SwitchPresetTest {

    @Test
    fun `修飾キーは Ctrl Alt Shift Win の順に並べる`() {
        val hotkey = Hotkey(HotkeyModifiers.SHIFT or HotkeyModifiers.CTRL, 0x32 /* '2' */)

        assertEquals("Ctrl+Shift+2", hotkey.label)
    }

    @Test
    fun `キー名は Windows の表示に合わせる`() {
        assertEquals("A", Hotkey.labelOfKey(0x41))
        assertEquals("1", Hotkey.labelOfKey(0x31))
        assertEquals("F2", Hotkey.labelOfKey(0x71))
        assertEquals("Enter", Hotkey.labelOfKey(0x0D))
        assertEquals("VK 0xE5", Hotkey.labelOfKey(0xE5))
    }

    @Test
    fun `同じキーかどうかは修飾キーと仮想キーの両方で判定する`() {
        val base = Hotkey(HotkeyModifiers.CTRL, 0x31)

        assertTrue(base.isSameAs(Hotkey(HotkeyModifiers.CTRL, 0x31)))
        assertTrue(!base.isSameAs(Hotkey(HotkeyModifiers.ALT, 0x31)))
        assertTrue(!base.isSameAs(Hotkey(HotkeyModifiers.CTRL, 0x32)))
    }

    @Test
    fun `プリセットを保存して読み戻せる`() {
        val presets = listOf(
            SwitchPreset(
                earbudsAddress = "AA:BB:CC:DD:EE:FF",
                earbudsName = "Liberty 4 NC",
                targetId = "f4:28:9d:c5:fb:90",
                targetName = "DELLTOWER",
                hotkey = Hotkey(HotkeyModifiers.CTRL or HotkeyModifiers.ALT, 0x31),
            ),
            SwitchPreset(
                earbudsAddress = "11:22:33:44:55:66",
                earbudsName = "Space A40",
                targetId = "aa:bb:cc:dd:ee:01",
                targetName = "OPPO Reno13 A",
            ),
        )

        assertEquals(presets, SwitchPresetCodec.decode(SwitchPresetCodec.encode(presets)))
    }

    @Test
    fun `壊れた行は捨てて読める行だけ残す`() {
        val text = buildString {
            append("AA:BB:CC:DD:EE:FF\tLiberty 4 NC\tt1\tPC\t6\t49\n")
            append("足りない行\n")
            append("\t\t\t\t\n")
            append("11:22:33:44:55:66\tSpace A40\tt2\tPhone\t-\t-\n")
        }

        val decoded = SwitchPresetCodec.decode(text)

        assertEquals(2, decoded.size)
        // 数値でないキー表記は未設定として扱う。
        assertNull(decoded[1].hotkey)
    }

    @Test
    fun `空文字は空リスト`() {
        assertEquals(emptyList<SwitchPreset>(), SwitchPresetCodec.decode(null))
        assertEquals(emptyList<SwitchPreset>(), SwitchPresetCodec.decode(""))
    }
}


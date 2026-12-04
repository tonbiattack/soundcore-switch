package com.tonbiattack.soundcoreswitch.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacAddressTest {

    @Test
    fun `区切りを除いて大文字にそろえる`() {
        assertEquals("F4289DC5FB90", MacAddress.normalize("f4:28:9d:c5:fb:90"))
        assertEquals("F4289DC5FB90", MacAddress.normalize("F4-28-9D-C5-FB-90"))
        assertEquals("F4289DC5FB90", MacAddress.normalize("F4289DC5FB90"))
    }

    @Test
    fun `形式が不正なら null`() {
        assertNull(MacAddress.normalize("F4:28:9D"))
        assertNull(MacAddress.normalize("F4:28:9D:C5:FB:ZZ"))
        assertNull(MacAddress.normalize(""))
    }

    @Test
    fun `バイト順が逆の並びも同じ端末として扱う`() {
        // 一覧は逆順で返る（docs/RESEARCH.md §9.2）。
        assertTrue(MacAddress.sameDevice("F4:28:9D:C5:FB:90", "90:FB:C5:9D:28:F4"))
        assertTrue(MacAddress.sameDevice("90:FB:C5:9D:28:F4", "F4:28:9D:C5:FB:90"))
        assertTrue(MacAddress.sameDevice("F4:28:9D:C5:FB:90", "f4:28:9d:c5:fb:90"))
    }

    @Test
    fun `別の端末は一致しない`() {
        assertFalse(MacAddress.sameDevice("F4:28:9D:C5:FB:90", "00:B3:2C:83:80:D8"))
        assertFalse(MacAddress.sameDevice(null, "00:B3:2C:83:80:D8"))
        assertFalse(MacAddress.sameDevice("F4:28:9D:C5:FB:90", null))
    }

    @Test
    fun `並びを保った比較は逆順を同一としない`() {
        assertTrue(MacAddress.sameOrder("F4:28:9D:C5:FB:90", "f4:28:9d:c5:fb:90"))
        assertFalse(MacAddress.sameOrder("F4:28:9D:C5:FB:90", "90:FB:C5:9D:28:F4"))
    }

    @Test
    fun `逆順は2回適用すると元に戻る`() {
        val value = "F4:28:9D:C5:FB:90"
        assertEquals(
            MacAddress.normalize(value),
            MacAddress.reverseBytes(MacAddress.reverseBytes(value)),
        )
    }
}

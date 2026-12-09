package com.tonbiattack.soundcoreswitch.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSnapshotCodecTest {

    @Test
    fun `往復して内容が保たれる`() {
        val snapshot = WidgetSnapshot(
            earbudsName = "soundcore Space A40",
            earbudsAddress = "88:0E:85:01:81:54",
            targets = listOf(
                WidgetSnapshot.WidgetTarget(
                    id = "F4:28:9D:C5:FB:90",
                    name = "DELLTOWER",
                    connected = true,
                    protected = true,
                ),
                WidgetSnapshot.WidgetTarget(
                    id = "AA:BB:CC:DD:EE:01",
                    name = "Pixel 10a",
                    connected = false,
                    protected = false,
                ),
            ),
            updatedAtMillis = 1_700_000_000_000,
        )

        val restored = WidgetSnapshotCodec.decode(WidgetSnapshotCodec.encode(snapshot))

        assertEquals(snapshot, restored)
    }

    @Test
    fun `タブと改行は名前に含めても1行に収まる`() {
        val snapshot = WidgetSnapshot(
            earbudsName = "tab\there",
            earbudsAddress = null,
            targets = listOf(
                WidgetSnapshot.WidgetTarget(
                    id = "AA",
                    name = "line\nbreak\there",
                    connected = false,
                    protected = false,
                ),
            ),
            updatedAtMillis = 1,
        )

        val encoded = WidgetSnapshotCodec.encode(snapshot)
        val restored = WidgetSnapshotCodec.decode(encoded)

        // 保存形式は「ヘッダ・取得時刻・イヤホン・接続先1件」の4行に収まる。
        assertEquals(4, encoded.split("\n").filter { it.isNotEmpty() }.size)
        assertEquals("tab here", restored?.earbudsName)
        assertEquals("line break here", restored?.targets?.single()?.name)
    }

    @Test
    fun `接続先が無くても往復できる`() {
        val snapshot = WidgetSnapshot(
            earbudsName = null,
            earbudsAddress = null,
            targets = emptyList(),
            updatedAtMillis = 42,
        )

        val restored = WidgetSnapshotCodec.decode(WidgetSnapshotCodec.encode(snapshot))

        assertEquals(snapshot, restored)
        assertTrue(restored!!.targets.isEmpty())
    }

    @Test
    fun `壊れた内容はnull`() {
        assertNull(WidgetSnapshotCodec.decode(""))
        assertNull(WidgetSnapshotCodec.decode("unknown\n1\n-\t-"))
        assertNull(WidgetSnapshotCodec.decode("widget-snapshot-v1\nnot-a-number\n-\t-"))
        assertNull(WidgetSnapshotCodec.decode("widget-snapshot-v1\n1\nbroken"))
    }

    @Test
    fun `項目数の足りない接続先は捨てる`() {
        val tab = "\t"
        val encoded = "widget-snapshot-v1\n100\nAA${tab}Buds\n" +
            "1${tab}0${tab}id-only\n" +
            "0${tab}0${tab}id2${tab}name2"

        val restored = WidgetSnapshotCodec.decode(encoded)

        assertEquals(1, restored?.targets?.size)
        assertEquals("id2", restored?.targets?.single()?.id)
        assertFalse(restored?.targets?.single()?.connected ?: true)
    }

    @Test
    fun `経過時間の表記`() {
        val now = 10_000_000L
        val snapshot = WidgetSnapshot(null, null, emptyList(), now)
        assertEquals("たった今", snapshot.ageLabel(now + 30_000))
        assertEquals("3分前", snapshot.ageLabel(now + 3 * 60_000))
        assertEquals("2時間前", snapshot.ageLabel(now + 2 * 3_600_000))
        assertEquals("1日前", snapshot.ageLabel(now + 26 * 3_600_000))
    }
}

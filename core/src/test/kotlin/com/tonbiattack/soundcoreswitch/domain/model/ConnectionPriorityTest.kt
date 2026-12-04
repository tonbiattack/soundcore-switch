package com.tonbiattack.soundcoreswitch.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionPriorityTest {

    private val a = "AA:00:00:00:00:01"
    private val b = "BB:00:00:00:00:02"
    private val c = "CC:00:00:00:00:03"
    private val d = "DD:00:00:00:00:04"

    @Test
    fun `先頭が最優先で、未設定は最後尾`() {
        val priority = ConnectionPriority(listOf(a, b))

        assertEquals(0, priority.rankOf(a))
        assertEquals(1, priority.rankOf(b))
        assertEquals(ConnectionPriority.UNRANKED, priority.rankOf(c))
        assertTrue(priority.contains(a))
        assertFalse(priority.contains(c))
    }

    @Test
    fun `実際に存在する端末を優先順に並べ、未設定は後ろへ回す`() {
        val priority = ConnectionPriority(listOf(c, a))

        assertEquals(listOf(c, a, b), priority.arrange(listOf(b, a, c)))
    }

    @Test
    fun `先頭へ移す`() {
        val priority = ConnectionPriority(listOf(a, b, c))
        assertEquals(listOf(c, a, b), priority.promote(c).orderedTargetIds)
    }

    @Test
    fun `上下に移動する`() {
        val priority = ConnectionPriority(listOf(a, b, c))

        assertEquals(listOf(b, a, c), priority.moveUp(b).orderedTargetIds)
        assertEquals(listOf(a, c, b), priority.moveDown(b).orderedTargetIds)
        // 端では変わらない。
        assertEquals(priority, priority.moveUp(a))
        assertEquals(priority, priority.moveDown(c))
    }

    @Test
    fun `消えた端末を掃除する`() {
        val priority = ConnectionPriority(listOf(a, b, c))
        assertEquals(listOf(a, c), priority.retain(listOf(a, c, d)).orderedTargetIds)
    }

    @Test
    fun `MAC の並びが逆でも同じ端末として扱う`() {
        val priority = ConnectionPriority(listOf("90:FB:C5:9D:28:F4"))
        // 一覧の並びで保存し、OS の値で引いても一致する。
        assertTrue(priority.contains("F4:28:9D:C5:FB:90"))
        assertFalse(priority.contains("00:B3:2C:83:80:D8"))
    }
}

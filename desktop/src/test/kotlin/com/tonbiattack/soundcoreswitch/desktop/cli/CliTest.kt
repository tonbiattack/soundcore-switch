package com.tonbiattack.soundcoreswitch.desktop.cli

import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.DisconnectBlockReason
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.SupportLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CLI の引数解析・選択ロジックのテスト。 */
class CliTest {

    private fun target(id: String, name: String, isThisDevice: Boolean = false) = MultipointTarget(
        id = MacAddress.normalize(id) ?: id,
        displayName = name,
        status = ConnectionStatus.CONNECTED,
        isThisDevice = isThisDevice,
    )

    private fun device(address: String, name: String) = EarbudsDevice(
        address = MacAddress.normalize(address) ?: address,
        displayName = name,
        model = com.tonbiattack.soundcoreswitch.domain.model.EarbudsModel(
            id = "liberty-4-nc",
            displayName = "Liberty 4 NC",
        ),
        supportLevel = SupportLevel.SUPPORTED,
        connection = ConnectionStatus.CONNECTED,
    )

    @Test
    fun `list は json 指定を読む`() {
        val parsed = parseArguments(listOf("list", "--json"))
        assertEquals(CliCommand.List(json = true), parsed.command)
    }

    @Test
    fun `switch は番号と既定タイムアウトを読む`() {
        val parsed = parseArguments(listOf("switch", "--target", "2"))
        val command = parsed.command as CliCommand.Switch
        assertEquals("2", command.targetSelector)
        assertEquals(60_000L, command.timeoutMillis)
        assertEquals(false, command.dryRun)
    }

    @Test
    fun `switch はイヤホンとタイムアウトと dry-run を読む`() {
        val parsed = parseArguments(
            listOf("switch", "--target", "Pixel", "--earbuds", "Space A40", "--timeout", "15", "--dry-run", "--json"),
        )
        val command = parsed.command as CliCommand.Switch
        assertEquals("Pixel", command.targetSelector)
        assertEquals("Space A40", command.earbudsSelector)
        assertEquals(15_000L, command.timeoutMillis)
        assertTrue(command.dryRun)
        assertTrue(command.json)
    }

    @Test
    fun `switch は target が無ければエラー`() {
        val parsed = parseArguments(listOf("switch"))
        assertNull(parsed.command)
        assertTrue(parsed.error!!.contains("--target"))
    }

    @Test
    fun `不明なコマンドはエラー`() {
        val parsed = parseArguments(listOf("frobnicate"))
        assertNull(parsed.command)
        assertTrue(parsed.error!!.contains("frobnicate"))
    }

    @Test
    fun `セレクタは数値と MAC と名前を区別する`() {
        assertEquals(CliSelector.Index(2), parseSelector("2"))
        assertEquals(CliSelector.Mac("AA-BB-CC-DD-EE-FF"), parseSelector("AA-BB-CC-DD-EE-FF"))
        assertEquals(CliSelector.Name("DELLTOWER"), parseSelector("DELLTOWER"))
    }

    @Test
    fun `番号は 1 始まりで範囲外は null`() {
        val targets = listOf(target("AA:BB:CC:DD:EE:01", "one"), target("AA:BB:CC:DD:EE:02", "two"))
        assertEquals("one", selectTarget(targets, CliSelector.Index(1))!!.displayName)
        assertEquals("two", selectTarget(targets, CliSelector.Index(2))!!.displayName)
        assertNull(selectTarget(targets, CliSelector.Index(0)))
        assertNull(selectTarget(targets, CliSelector.Index(3)))
    }

    @Test
    fun `MAC はバイト順の違いを吸収する`() {
        val targets = listOf(target("90:FB:C5:9D:28:F4", "DELLTOWER"))
        val found = selectTarget(targets, CliSelector.Mac("F4:28:9D:C5:FB:90"))
        assertEquals("DELLTOWER", found!!.displayName)
    }

    @Test
    fun `名前は大文字小文字を区別しない部分一致`() {
        val targets = listOf(target("AA:BB:CC:DD:EE:01", "Pixel 10a"))
        assertEquals("Pixel 10a", selectTarget(targets, CliSelector.Name("pixel"))!!.displayName)
        assertNull(selectTarget(targets, CliSelector.Name("oppo")))
    }

    @Test
    fun `イヤホンは前回選択と1台のみを既定にする`() {
        val devices = listOf(device("88:0E:85:01:81:54", "Space A40"))
        assertEquals(
            "Space A40",
            selectEarbuds(devices, null, "88:0E:85:01:81:54")!!.displayName,
        )
        assertEquals("Space A40", selectEarbuds(devices, null, null)!!.displayName)
        assertNull(selectEarbuds(devices, CliSelector.Index(2), null))
    }

    @Test
    fun `MAC でイヤホンを選べる`() {
        val devices = listOf(
            device("88:0E:85:01:81:54", "Space A40"),
            device("E8:EE:CC:B9:D0:08", "Liberty 4 NC"),
        )
        assertEquals(
            "Liberty 4 NC",
            selectEarbuds(devices, CliSelector.Mac("08:D0:B9:CC:EE:E8"), null)!!.displayName,
        )
    }

    @Test
    fun `JSON 文字列は引用符と制御文字をエスケープする`() {
        assertEquals("\"a\\\"b\"", jsonString("a\"b"))
        assertEquals("\"a\\\\b\"", jsonString("a\\b"))
        assertEquals("\"デル\"", jsonString("デル"))
    }

    @Test
    fun `FailureReason の名前は JSON 用に短くする`() {
        assertEquals("busy", failureReasonName(FailureReason.Busy))
        assertEquals("timeout", failureReasonName(FailureReason.Timeout))
        assertEquals(
            "cannot_free_slot",
            failureReasonName(FailureReason.CannotFreeConnectionSlot(DisconnectBlockReason.CutThisDevice)),
        )
    }
}

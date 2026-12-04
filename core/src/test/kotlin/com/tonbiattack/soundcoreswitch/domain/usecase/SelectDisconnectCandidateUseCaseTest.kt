package com.tonbiattack.soundcoreswitch.domain.usecase

import com.tonbiattack.soundcoreswitch.domain.model.DisconnectBlockReason
import com.tonbiattack.soundcoreswitch.domain.model.ProtectionSettings
import com.tonbiattack.soundcoreswitch.testing.target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 切断候補の選択を検証する。
 *
 * 最重要の性質は「誤って必要な端末を切らないこと」。
 * 切断してよいと確信できない場合は、候補を返さずに理由を返す。
 */
class SelectDisconnectCandidateUseCaseTest {

    private val useCase = SelectDisconnectCandidateUseCase()

    private val thisDevice = target(id = "F0:00:00:00:00:10", displayName = "Pixel 9")
    private val pc = target(id = "F0:00:00:00:00:20", displayName = "DESKTOP-A")
    private val tablet = target(id = "F0:00:00:00:00:30", displayName = "Tablet A")

    @Test
    fun `操作元を特定できていれば候補から除外する`() {
        val selection = useCase.select(
            connected = listOf(thisDevice, pc),
            protection = ProtectionSettings(),
            thisDeviceId = thisDevice.id,
        )

        assertTrue(selection.hasCandidates)
        assertEquals(listOf(pc.id), selection.candidates.map { it.id })
    }

    @Test
    fun `保護された端末は候補にしない`() {
        val selection = useCase.select(
            connected = listOf(thisDevice, pc, tablet),
            protection = ProtectionSettings(protectedTargetIds = setOf(pc.id)),
            thisDeviceId = thisDevice.id,
        )

        assertTrue(selection.hasCandidates)
        assertEquals(listOf(tablet.id), selection.candidates.map { it.id })
    }

    @Test
    fun `すべて保護されていれば候補を返さない`() {
        val selection = useCase.select(
            connected = listOf(thisDevice, pc),
            protection = ProtectionSettings(protectedTargetIds = setOf(thisDevice.id, pc.id)),
            thisDeviceId = thisDevice.id,
        )

        assertFalse(selection.hasCandidates)
        assertTrue(selection.blockReason is DisconnectBlockReason.AllProtected)
    }

    @Test
    fun `操作元しか接続されていなければ候補を返さない`() {
        val selection = useCase.select(
            connected = listOf(thisDevice),
            protection = ProtectionSettings(),
            thisDeviceId = thisDevice.id,
        )

        assertFalse(selection.hasCandidates)
        assertEquals(DisconnectBlockReason.OnlyThisDevice, selection.blockReason)
    }

    @Test
    fun `操作元を MAC でも名前でも特定できなければ候補を返さない`() {
        // 2026-12-03: Windows で MAC が取れず名前も渡していなかったため、
        // 「保護対象以外すべて」を切断候補にしてしまい、自分が動いている PC の
        // 接続を切った。判断できないときは切らない。
        val selection = useCase.select(
            connected = listOf(thisDevice, pc),
            protection = ProtectionSettings(),
            thisDeviceId = null,
        )

        assertFalse(selection.hasCandidates)
        assertEquals(DisconnectBlockReason.CannotIdentifyThisDevice, selection.blockReason)
    }

    @Test
    fun `MAC が取れなくても名前で操作元を除外できる`() {
        // Android 10 以降はローカル MAC を取得できないため、名前で照合する。
        // これが実質的な操作元の特定手段になる。
        val selection = useCase.select(
            connected = listOf(thisDevice, pc),
            protection = ProtectionSettings(),
            thisDeviceId = null,
            thisDeviceName = "Pixel 9",
        )

        assertTrue(selection.hasCandidates)
        assertEquals(listOf(pc.id), selection.candidates.map { it.id })
    }

    @Test
    fun `名前で照合するとき大文字小文字と前後の空白を無視する`() {
        val selection = useCase.select(
            connected = listOf(thisDevice, pc),
            protection = ProtectionSettings(),
            thisDeviceId = null,
            thisDeviceName = "  pixel 9  ",
        )

        assertEquals(listOf(pc.id), selection.candidates.map { it.id })
    }

    @Test
    fun `名前で照合して操作元しか残らなければ候補を返さない`() {
        val selection = useCase.select(
            connected = listOf(thisDevice),
            protection = ProtectionSettings(),
            thisDeviceId = null,
            thisDeviceName = "Pixel 9",
        )

        assertFalse(selection.hasCandidates)
        assertEquals(DisconnectBlockReason.OnlyThisDevice, selection.blockReason)
    }

    @Test
    fun `MAC が取れていれば名前より優先する`() {
        // 同名の端末があっても、MAC が分かっていれば正確に除外できる。
        val sameName = target(id = "AA:AA:AA:AA:AA:09", displayName = "Pixel 9")

        val selection = useCase.select(
            connected = listOf(thisDevice, sameName),
            protection = ProtectionSettings(),
            thisDeviceId = thisDevice.id,
            thisDeviceName = "Pixel 9",
        )

        // MAC で除外するため、同名の別端末は候補に残る。
        assertEquals(listOf(sameName.id), selection.candidates.map { it.id })
    }

    @Test
    fun `一覧の MAC が逆順でも操作元を正しく除外する`() {
        // 一覧はイヤホンが持つ並び（バイト逆順）で返る。OS の値は正順。
        // 2026-12-04 の実機確認で、この2つを単純比較すると一致しないことが分かった。
        val thisPcInList = target(id = "90:FB:C5:9D:28:F4", displayName = "DELLTOWER")
        val otherPc = target(id = "00:B3:2C:83:80:D8", displayName = "DESKTOP-ILQVMVD")

        val selection = useCase.select(
            connected = listOf(thisPcInList, otherPc),
            protection = ProtectionSettings(),
            thisDeviceId = "F4:28:9D:C5:FB:90",
        )

        assertEquals(listOf(otherPc.id), selection.candidates.map { it.id })
    }

    @Test
    fun `接続中の端末が無ければ候補を返さない`() {
        val selection = useCase.select(
            connected = emptyList(),
            protection = ProtectionSettings(),
            thisDeviceId = thisDevice.id,
        )

        assertFalse(selection.hasCandidates)
        assertEquals(DisconnectBlockReason.NoConnectedTargets, selection.blockReason)
    }

    @Test
    fun `同一性は MAC で判定し、同名でも別端末として扱う`() {
        // 同名の端末が2台あっても、ID が違えば別物として扱う。
        val sameNameA = target(id = "AA:AA:AA:AA:AA:01", displayName = "soundcore Liberty 4 NC")
        val sameNameB = target(id = "AA:AA:AA:AA:AA:02", displayName = "soundcore Liberty 4 NC")

        val selection = useCase.select(
            connected = listOf(sameNameA, sameNameB),
            protection = ProtectionSettings(protectedTargetIds = setOf(sameNameA.id)),
            // 操作元はどちらでもない端末（ID で判定することの確認）。
            thisDeviceId = thisDevice.id,
        )

        // 保護された A だけが除外される。
        assertTrue(selection.hasCandidates)
        assertEquals(listOf(sameNameB.id), selection.candidates.map { it.id })
    }

    @Test
    fun `端末名が変わっても保護設定は ID で維持される`() {
        // 保護設定は ID で保持するため、表示名が変わっても有効。
        val renamed = target(id = pc.id, displayName = "DESKTOP-A（改名後）")

        // 操作元と保護対象の2台だけが接続中。保護対象は切れず、操作元も切れない。
        val selection = useCase.select(
            connected = listOf(thisDevice, renamed),
            protection = ProtectionSettings(protectedTargetIds = setOf(pc.id)),
            thisDeviceId = thisDevice.id,
        )

        assertFalse(selection.hasCandidates)
        assertEquals(DisconnectBlockReason.OnlyThisDevice, selection.blockReason)
    }

    @Test
    fun `保護設定の追加と解除ができる`() {
        val settings = ProtectionSettings()
        assertFalse(settings.isProtected(pc.id))

        val protected = settings.protect(pc.id)
        assertTrue(protected.isProtected(pc.id))
        assertFalse(protected.allowsDisconnect(pc.id))

        val unprotected = protected.unprotect(pc.id)
        assertFalse(unprotected.isProtected(pc.id))
        assertTrue(unprotected.allowsDisconnect(pc.id))
    }
}

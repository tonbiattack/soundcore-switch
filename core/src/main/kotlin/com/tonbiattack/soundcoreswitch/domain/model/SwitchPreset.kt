package com.tonbiattack.soundcoreswitch.domain.model

/**
 * グローバルホットキーで使う修飾キー。
 *
 * 値は Win32 の `MOD_ALT` / `MOD_CONTROL` / `MOD_SHIFT` / `MOD_WIN` と同じにしてある。
 * 変換誤りを防ぐため、プラットフォーム側で値をそのまま渡せるようにするのが目的。
 */
object HotkeyModifiers {
    const val ALT = 0x0001
    const val CTRL = 0x0002
    const val SHIFT = 0x0004
    const val WIN = 0x0008
}

/**
 * グローバルホットキーの組み合わせ。
 *
 * @param modifiers [HotkeyModifiers] のビット和。
 * @param virtualKey Windows の仮想キーコード（`VK_*`）。
 */
data class Hotkey(
    val modifiers: Int,
    val virtualKey: Int,
) {
    /** 画面・ログに出す表記。例: `Ctrl+Alt+2`。 */
    val label: String
        get() {
            val parts = buildList {
                if (modifiers and HotkeyModifiers.CTRL != 0) add("Ctrl")
                if (modifiers and HotkeyModifiers.ALT != 0) add("Alt")
                if (modifiers and HotkeyModifiers.SHIFT != 0) add("Shift")
                if (modifiers and HotkeyModifiers.WIN != 0) add("Win")
                add(labelOfKey(virtualKey))
            }
            return parts.joinToString("+")
        }

    /** 同じ組み合わせか。 */
    fun isSameAs(other: Hotkey): Boolean =
        modifiers == other.modifiers && virtualKey == other.virtualKey

    companion object {
        /**
         * 仮想キーコードの表示名。
         *
         * 修飾キー無しのキーは多数あるため、よく使うものだけ名前を付け、
         * 残りは `VK 0x..` として出す。名前を間違えるより無難である。
         */
        fun labelOfKey(virtualKey: Int): String = when (virtualKey) {
            in 'A'.code..'Z'.code -> virtualKey.toChar().toString()
            in '0'.code..'9'.code -> virtualKey.toChar().toString()
            in 0x70..0x87 -> "F${virtualKey - 0x70 + 1}" // F1..F24
            0x20 -> "Space"
            0x09 -> "Tab"
            0x0D -> "Enter"
            0x1B -> "Esc"
            0x25 -> "Left"
            0x26 -> "Up"
            0x27 -> "Right"
            0x28 -> "Down"
            0x21 -> "PageUp"
            0x22 -> "PageDown"
            0x23 -> "End"
            0x24 -> "Home"
            0x2D -> "Insert"
            0x2E -> "Delete"
            0xBA -> ";"
            0xBB -> "="
            0xBC -> ","
            0xBD -> "-"
            0xBE -> "."
            0xBF -> "/"
            0xC0 -> "`"
            0xDB -> "["
            0xDC -> "\\"
            0xDD -> "]"
            0xDE -> "'"
            else -> "VK 0x%02X".format(virtualKey)
        }
    }
}

/**
 * ホットキーで直接切り替えるためのプリセット。
 *
 * イヤホンと接続先を **ID で保持**する。表示名は変更され得るし同名の接続先も
 * あり得るため、名前で保持すると別の端末へ切り替わる危険がある（Issue #55）。
 * 実行時には実機から最新の一覧を取り直し、対象が存在するか確かめてから送る。
 *
 * @param earbudsAddress 対象イヤホンの Bluetooth アドレス。
 * @param earbudsName 表示用のイヤホン名（変わっても照合には使わない）。
 * @param targetId 接続先の ID（イヤホンが報告する MAC。バイト順はイヤホン側の表記）。
 * @param targetName 表示用の接続先名。
 * @param hotkey 割り当てるキー。null なら未割り当て（一覧には出る）。
 */
data class SwitchPreset(
    val earbudsAddress: String,
    val earbudsName: String,
    val targetId: String,
    val targetName: String,
    val hotkey: Hotkey? = null,
) {
    /** 同じイヤホン・同じ接続先を指すかを判定するキー。 */
    val key: String
        get() = "${earbudsAddress.lowercase()}|${targetId.lowercase()}"
}

/**
 * [SwitchPreset] の保存形式。
 *
 * 1行1件、タブ区切り。`Properties` にも DataStore の文字列にも同じ形で入れられる。
 * 読み込みは壊れた行を捨てる（設定ファイルは手で編集され得る）。
 */
object SwitchPresetCodec {
    private const val SEPARATOR = "\t"
    private const val LINE_SEPARATOR = "\n"

    fun encode(presets: List<SwitchPreset>): String =
        presets.joinToString(LINE_SEPARATOR) { preset ->
            listOf(
                preset.earbudsAddress,
                preset.earbudsName,
                preset.targetId,
                preset.targetName,
                preset.hotkey?.modifiers?.toString() ?: "",
                preset.hotkey?.virtualKey?.toString() ?: "",
            ).joinToString(SEPARATOR)
        }

    fun decode(text: String?): List<SwitchPreset> {
        if (text.isNullOrBlank()) return emptyList()
        return text.lineSequence()
            .mapNotNull(::decodeLine)
            .distinctBy { it.key }
            .toList()
    }

    private fun decodeLine(line: String): SwitchPreset? {
        if (line.isBlank()) return null
        val parts = line.split(SEPARATOR)
        if (parts.size < 4) return null
        val address = parts[0].trim()
        val targetId = parts[2].trim()
        if (address.isEmpty() || targetId.isEmpty()) return null
        val modifiers = parts.getOrNull(4)?.trim()?.toIntOrNull()
        val virtualKey = parts.getOrNull(5)?.trim()?.toIntOrNull()
        val hotkey = if (modifiers != null && virtualKey != null && virtualKey > 0) {
            Hotkey(modifiers = modifiers, virtualKey = virtualKey)
        } else {
            null
        }
        return SwitchPreset(
            earbudsAddress = address,
            earbudsName = parts[1],
            targetId = targetId,
            targetName = parts[3],
            hotkey = hotkey,
        )
    }
}

package com.tonbiattack.soundcoreswitch.desktop.cli

import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget

/**
 * 接続先・イヤホンの選び方。
 *
 * コマンドラインから指定できるのは次の3通り:
 * - 番号（`list` が出す 1 始まりの番号）
 * - MAC（バイト順の違いは問わない。OS の表記でも一覧の表記でもよい）
 * - 名前の一部（大文字小文字を区別しない部分一致）
 */
sealed interface CliSelector {
    /** `list` が表示する 1 始まりの番号。 */
    data class Index(val value: Int) : CliSelector

    /** MAC アドレス。 */
    data class Mac(val value: String) : CliSelector

    /** 名前の一部。 */
    data class Name(val value: String) : CliSelector
}

/** 文字列を [CliSelector] として解釈する。数値なら番号として扱う。 */
fun parseSelector(text: String): CliSelector {
    val trimmed = text.trim()
    val number = trimmed.toIntOrNull()
    return if (number != null) {
        CliSelector.Index(number)
    } else if (trimmed.count { it == ':' || it == '-' } == 5) {
        CliSelector.Mac(trimmed)
    } else {
        CliSelector.Name(trimmed)
    }
}

/**
 * 接続先を選ぶ。見つからなければ null。
 *
 * 番号は 1 始まり（画面の番号と揃える）。範囲外なら null を返す。
 */
fun selectTarget(targets: List<MultipointTarget>, selector: CliSelector): MultipointTarget? =
    when (selector) {
        is CliSelector.Index -> targets.getOrNull(selector.value - 1)
        is CliSelector.Mac -> targets.firstOrNull { MacAddress.sameDevice(it.id, selector.value) }
        is CliSelector.Name -> targets.firstOrNull {
            it.displayName.contains(selector.value, ignoreCase = true)
        }
    }

/**
 * イヤホンを選ぶ。見つからなければ null。
 *
 * [lastSelectedAddress] は「前回選んだイヤホン」。指定が無いときの既定として使う。
 */
fun selectEarbuds(
    devices: List<EarbudsDevice>,
    selector: CliSelector?,
    lastSelectedAddress: String?,
): EarbudsDevice? = when (selector) {
    null -> devices.firstOrNull { it.address == lastSelectedAddress }
        ?: devices.singleOrNull()
    is CliSelector.Index -> devices.getOrNull(selector.value - 1)
    is CliSelector.Mac -> devices.firstOrNull { MacAddress.sameDevice(it.address, selector.value) }
    is CliSelector.Name -> devices.firstOrNull {
        it.displayName.contains(selector.value, ignoreCase = true)
    }
}

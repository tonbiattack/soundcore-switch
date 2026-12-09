package com.tonbiattack.soundcoreswitch.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import com.tonbiattack.soundcoreswitch.domain.model.Hotkey
import com.tonbiattack.soundcoreswitch.domain.model.HotkeyModifiers

/**
 * Compose のキー入力からホットキー（Windows の仮想キー）へ変換する。
 *
 * Windows の `RegisterHotKey` は仮想キーコードを要求する。Compose の [Key] は
 * 文字キー以外の対応が環境で揺れるため、**対応表に載っているキーだけ**を受け付ける。
 * 未対応のキーは null を返し、呼び出し側は「このキーは使えません」と案内する。
 */
object HotkeyMapping {

    /**
     * 押されたキーをホットキーへ変換する。
     *
     * 修飾キー単独（Ctrl だけ等）はキーとして扱わない。
     * 修飾キーが1つも押されていない場合も、アプリの操作と衝突しやすいので受け付けない。
     */
    fun fromEvent(event: KeyEvent): Hotkey? {
        val virtualKey = virtualKeyOf(event.key) ?: return null
        var modifiers = 0
        if (event.isAltPressed) modifiers = modifiers or HotkeyModifiers.ALT
        if (event.isCtrlPressed) modifiers = modifiers or HotkeyModifiers.CTRL
        if (event.isShiftPressed) modifiers = modifiers or HotkeyModifiers.SHIFT
        if (event.isMetaPressed) modifiers = modifiers or HotkeyModifiers.WIN
        if (modifiers == 0) return null
        return Hotkey(modifiers, virtualKey)
    }

    /** Compose の [Key] から Windows の仮想キーコードを引く。未対応は null。 */
    fun virtualKeyOf(key: Key): Int? = when (key) {
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J,
        Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T,
        Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
        -> VK_A + (key.keyCode - Key.A.keyCode).toInt()

        Key.Zero, Key.One, Key.Two, Key.Three, Key.Four,
        Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine,
        -> VK_0 + (key.keyCode - Key.Zero.keyCode).toInt()

        Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6,
        Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12,
        -> VK_F1 + (key.keyCode - Key.F1.keyCode).toInt()

        Key.DirectionLeft -> VK_LEFT
        Key.DirectionUp -> VK_UP
        Key.DirectionRight -> VK_RIGHT
        Key.DirectionDown -> VK_DOWN
        Key.Home -> VK_HOME
        Key.MoveEnd -> VK_END
        Key.PageUp -> VK_PRIOR
        Key.PageDown -> VK_NEXT
        Key.Insert -> VK_INSERT
        Key.Delete -> VK_DELETE
        Key.Enter -> VK_RETURN
        Key.Escape -> VK_ESCAPE
        Key.Spacebar -> VK_SPACE
        Key.Tab -> VK_TAB
        Key.Backspace -> VK_BACK
        else -> null
    }

    private const val VK_BACK = 0x08
    private const val VK_TAB = 0x09
    private const val VK_RETURN = 0x0D
    private const val VK_ESCAPE = 0x1B
    private const val VK_SPACE = 0x20
    private const val VK_PRIOR = 0x21
    private const val VK_NEXT = 0x22
    private const val VK_END = 0x23
    private const val VK_HOME = 0x24
    private const val VK_LEFT = 0x25
    private const val VK_UP = 0x26
    private const val VK_RIGHT = 0x27
    private const val VK_DOWN = 0x28
    private const val VK_INSERT = 0x2D
    private const val VK_DELETE = 0x2E
    private const val VK_0 = 0x30
    private const val VK_A = 0x41
    private const val VK_F1 = 0x70
}


package com.tonbiattack.soundcoreswitch.desktop.platform

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import com.tonbiattack.soundcoreswitch.domain.model.Hotkey
import com.tonbiattack.soundcoreswitch.domain.model.SwitchPreset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Windows のグローバルホットキー（Issue #55）。
 *
 * `RegisterHotKey` は**登録したスレッドでメッセージループを回さないと発火しない**。
 * そのため専用スレッドを1本立て、メッセージを取得しながら登録・解除の依頼を処理する。
 * GUI スレッドで登録すると、画面が忙しいときに取りこぼす。
 *
 * 登録できなかったキー（他アプリと衝突など）は、プリセットのキーごとの理由として返す。
 * 失敗しても他のプリセットの登録は続ける。
 *
 * @param onTriggered ホットキーが押されたときの通知。**このクラスの専用スレッド**で呼ぶ。
 */
class GlobalHotkeyManager(
    private val onTriggered: (String) -> Unit,
) : AutoCloseable {

    private val user32 = User32.INSTANCE

    /** ホットキーの処理スレッドへ渡す依頼。 */
    private val tasks = LinkedBlockingQueue<() -> Unit>()

    /** 登録中の ID → プリセットのキー。**専用スレッドからのみ触る**。 */
    private val bindings = LinkedHashMap<Int, String>()

    private var nextId = 1

    @Volatile
    private var running = true

    private val thread = Thread({ loop() }, "soundcore-hotkey").apply {
        isDaemon = true
        start()
    }

    /**
     * プリセットの割り当てを登録し直す。
     *
     * @return 登録できなかったプリセット（キー→理由）。空ならすべて登録できた。
     */
    fun apply(presets: List<SwitchPreset>): Map<String, String> {
        val result = CompletableFuture<Map<String, String>>()
        tasks.put { result.complete(reregister(presets)) }
        return try {
            result.get(10, TimeUnit.SECONDS)
        } catch (e: Exception) {
            // スレッドが応答しない場合でも画面を止めない。次の変更で作り直される。
            emptyMap()
        }
    }

    override fun close() {
        running = false
        runCatching {
            tasks.offer {
                bindings.keys.toList().forEach { id -> runCatching { user32.UnregisterHotKey(null, id) } }
                bindings.clear()
            }
        }
        runCatching { thread.join(1_000) }
    }

    /** メッセージループ。ホットキーの発火と登録依頼をここで処理する。 */
    private fun loop() {
        val msg = WinUser.MSG()
        while (running) {
            while (user32.PeekMessage(msg, null, 0, 0, PM_REMOVE)) {
                if (msg.message == WinUser.WM_HOTKEY) {
                    val presetKey = bindings[msg.wParam.toInt()]
                    if (presetKey != null) {
                        runCatching { onTriggered(presetKey) }
                    }
                }
            }
            tasks.poll(30, TimeUnit.MILLISECONDS)?.invoke()
        }
    }

    /** すべて解除してから登録し直す。専用スレッドで実行する。 */
    private fun reregister(presets: List<SwitchPreset>): Map<String, String> {
        bindings.keys.toList().forEach { id -> runCatching { user32.UnregisterHotKey(null, id) } }
        bindings.clear()

        val issues = LinkedHashMap<String, String>()
        val used = HashMap<Hotkey, String>()
        presets.forEach { preset ->
            val hotkey = preset.hotkey ?: return@forEach
            if (used.containsKey(hotkey)) {
                issues[preset.key] = "同じキーが既に使われています"
                return@forEach
            }
            used[hotkey] = preset.key
            val id = nextId++
            if (user32.RegisterHotKey(null, id, hotkey.modifiers, hotkey.virtualKey)) {
                bindings[id] = preset.key
            } else {
                // 他のアプリが同じキーを押さえている（ERROR_HOTKEY_ALREADY_REGISTERED = 1409）。
                issues[preset.key] = "他のアプリが同じキーを使っています"
            }
        }
        return issues
    }

    private companion object {
        /** `PeekMessage` の取り出しフラグ（JNA の `WinUser` には定義が無い）。 */
        const val PM_REMOVE = 0x0001
    }
}


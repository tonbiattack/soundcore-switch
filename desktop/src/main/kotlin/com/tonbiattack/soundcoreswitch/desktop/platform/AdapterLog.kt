package com.tonbiattack.soundcoreswitch.desktop.platform

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * アダプタの診断ログをファイルに追記する。
 *
 * 「切り替えの途中で接続が切れた」「切断候補を選べない」といった判断は
 * 画面に出ないため、後から原因を追えるようにする。
 *
 * 書き込む文字列は呼び出し側が
 * [com.tonbiattack.soundcoreswitch.domain.model.LogRedaction] で伏字化したものを渡す前提。
 * **MAC アドレスや端末名をそのまま書かない**（プロジェクトのプライバシー方針）。
 *
 * ログが書けなくてもアプリを止めない。肥大化を避けるため上限を超えたら作り直す。
 */
internal class AdapterLog(private val file: File) {

    /** このサイズを超えたら古い内容を捨てる。 */
    private val maxBytes = 256L * 1024L

    /** 1行追記する。 */
    fun write(message: String) {
        try {
            val parent = file.parentFile
            if (parent != null && !parent.isDirectory) parent.mkdirs()
            if (file.isFile && file.length() > maxBytes) file.delete()
            file.appendText("${LocalDateTime.now().format(FORMAT)} $message\n")
        } catch (e: Exception) {
            // ログが書けないだけで動作は継続できる。
        }
    }

    private companion object {
        /** 時刻の書式。ソートしやすい形にする。 */
        val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    }
}

package com.tonbiattack.soundcoreswitch.presentation

/**
 * ウィジェットとクイック設定タイルに出す「最後に取得できた状態」。
 *
 * 常駐して通信し続けることはしない（仕様書の方針）。アプリを操作したときに
 * 取得できた内容を保存し、ウィジェットはそれを「最終更新」付きで表示する。
 * 古い内容を最新と誤認させないため、[updatedAtMillis] を必ず併記する。
 *
 * 保存するのは端末内だけ。外部送信はしない。
 */
data class WidgetSnapshot(
    /** 接続先を取得したイヤホンの名前。未選択なら null。 */
    val earbudsName: String?,
    /** 接続先を取得したイヤホンの MAC。ウィジェットから切り替えるときに使う。 */
    val earbudsAddress: String?,
    /** 接続先の一覧。空なら「接続先なし」として扱う。 */
    val targets: List<WidgetTarget>,
    /** 取得した時刻（epoch millis）。 */
    val updatedAtMillis: Long,
) {

    /** ウィジェットに出す接続先1件。 */
    data class WidgetTarget(
        val id: String,
        val name: String,
        val connected: Boolean,
        val protected: Boolean,
    )

    /** 「たった今」「3分前」のような経過時間の表記。 */
    fun ageLabel(nowMillis: Long): String {
        val elapsed = (nowMillis - updatedAtMillis).coerceAtLeast(0)
        val minutes = elapsed / 60_000
        val hours = minutes / 60
        return when {
            minutes < 1 -> "たった今"
            hours < 1 -> "${minutes}分前"
            hours < 24 -> "${hours}時間前"
            else -> "${hours / 24}日前"
        }
    }
}

/**
 * [WidgetSnapshot] の保存形式。
 *
 * 保存先は SharedPreferences の文字列なので、タブ区切りの行で表す。
 * 端末内に閉じる。壊れた内容は null にして「未取得」として扱う。
 */
object WidgetSnapshotCodec {

    private const val HEADER = "widget-snapshot-v1"
    private const val SEPARATOR = '\t'
    private const val EMPTY = "-"
    private const val MAX_TARGETS = 8

    /** 文字列を1行に収める。タブと改行は空白へ置き換える。 */
    fun sanitize(value: String): String =
        value.replace(SEPARATOR, ' ').replace('\n', ' ').replace('\r', ' ')

    /** 保存形式へ変換する。 */
    fun encode(snapshot: WidgetSnapshot): String = buildString {
        append(HEADER)
        append('\n')
        append(snapshot.updatedAtMillis)
        append('\n')
        append(snapshot.earbudsAddress ?: EMPTY)
        append(SEPARATOR)
        append(snapshot.earbudsName?.let(::sanitize) ?: EMPTY)
        append('\n')
        snapshot.targets.take(MAX_TARGETS).forEach { target ->
            append(if (target.connected) '1' else '0')
            append(SEPARATOR)
            append(if (target.protected) '1' else '0')
            append(SEPARATOR)
            append(target.id)
            append(SEPARATOR)
            append(sanitize(target.name))
            append('\n')
        }
    }

    /** 保存形式から復元する。形式が違う・読めない場合は null。 */
    fun decode(text: String): WidgetSnapshot? {
        val lines = text.trimEnd('\n').split('\n')
        if (lines.size < 3 || lines[0] != HEADER) return null
        val updatedAt = lines[1].toLongOrNull() ?: return null
        val head = lines[2].split(SEPARATOR)
        if (head.size != 2) return null
        val address = head[0].takeIf { it != EMPTY }
        val name = head[1].takeIf { it != EMPTY }
        val targets = lines.drop(3)
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val fields = line.split(SEPARATOR)
                if (fields.size != 4) return@mapNotNull null
                val id = fields[2]
                if (id.isEmpty()) return@mapNotNull null
                WidgetSnapshot.WidgetTarget(
                    id = id,
                    name = fields[3],
                    connected = fields[0] == "1",
                    protected = fields[1] == "1",
                )
            }
            .take(MAX_TARGETS)
        return WidgetSnapshot(
            earbudsName = name,
            earbudsAddress = address,
            targets = targets,
            updatedAtMillis = updatedAt,
        )
    }
}

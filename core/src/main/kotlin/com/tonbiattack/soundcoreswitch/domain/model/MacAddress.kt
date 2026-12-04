package com.tonbiattack.soundcoreswitch.domain.model

/**
 * MAC アドレスの比較。
 *
 * イヤホンが返す接続先一覧の MAC は、**OS が返す MAC を逆順に並べた並び**になっている
 * （`docs/RESEARCH.md` §9.2）。たとえばこの PC の無線 MAC が `F4:28:9D:C5:FB:90` のとき、
 * 一覧には `90:FB:C5:9D:28:F4` として現れる。
 *
 * 一覧の値をそのままコマンドの body に渡すのは正しい（§3.4）ので、送信時には手を加えない。
 * 一方で「この端末自身か」を比べるときは、OS 側の値と一覧側の値で並びが違うため、
 * 単純な文字列比較では一致しない。ここで並びの違いを吸収する。
 */
object MacAddress {

    /** 区切りを除いて大文字にした 12 文字。形式が不正なら null。 */
    fun normalize(value: String): String? {
        val cleaned = value.replace(":", "").replace("-", "").replace(".", "").uppercase()
        if (cleaned.length != 12 || cleaned.any { it !in "0123456789ABCDEF" }) return null
        return cleaned
    }

    /** 並びを保ったまま同一かを判定する。 */
    fun sameOrder(a: String, b: String): Boolean {
        val left = normalize(a) ?: return false
        val right = normalize(b) ?: return false
        return left == right
    }

    /**
     * バイトの並び順が逆でも同一のアドレスかを判定する。
     *
     * OS 側の正順とイヤホンの逆順の両方を受け付けるために使う。
     */
    fun sameDevice(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val left = normalize(a) ?: return false
        val right = normalize(b) ?: return false
        return left == right || left == reverseBytes(right)
    }

    /** `AABBCCDDEEFF` を `FFEEDDCCBBAA` にする。 */
    fun reverseBytes(value: String): String {
        val normalized = normalize(value) ?: return value
        return normalized.chunked(2).reversed().joinToString("")
    }
}

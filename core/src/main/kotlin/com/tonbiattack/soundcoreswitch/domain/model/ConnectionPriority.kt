package com.tonbiattack.soundcoreswitch.domain.model

/**
 * 接続先の優先順位。
 *
 * 先頭が最優先。イヤホン本体に優先順位を保存する手段はないため
 * （`docs/RESEARCH.md` §9.1）、端末内に [orderedTargetIds] として保持する。
 *
 * ID は一覧が返す MAC をそのまま使う。並びの揺れは [MacAddress.sameDevice] で吸収する。
 */
data class ConnectionPriority(
    val orderedTargetIds: List<String> = emptyList(),
) {

    /** 優先順位（小さいほど優先）。未設定なら [UNRANKED]。 */
    fun rankOf(targetId: String): Int {
        val index = orderedTargetIds.indexOfFirst { MacAddress.sameDevice(it, targetId) }
        return if (index >= 0) index else UNRANKED
    }

    /** 優先順位が設定されているか。 */
    fun contains(targetId: String): Boolean = rankOf(targetId) != UNRANKED

    /**
     * 指定した順に並べ替える。含まれない ID は優先順位の後ろへ回す。
     *
     * 並べ替えの結果は既存の並びを保ったうえで、指定された順に前に寄せる。
     */
    fun withOrder(ids: List<String>): ConnectionPriority {
        val deduped = ids.distinct()
        val rest = orderedTargetIds.filter { existing ->
            deduped.none { MacAddress.sameDevice(it, existing) }
        }
        return copy(orderedTargetIds = deduped + rest)
    }

    /** [targetId] を先頭へ移す。 */
    fun promote(targetId: String): ConnectionPriority {
        val rest = orderedTargetIds.filter { !MacAddress.sameDevice(it, targetId) }
        return copy(orderedTargetIds = listOf(targetId) + rest)
    }

    /** [targetId] を1つ上へ移す。すでに先頭なら変わらない。 */
    fun moveUp(targetId: String): ConnectionPriority {
        val index = orderedTargetIds.indexOfFirst { MacAddress.sameDevice(it, targetId) }
        if (index <= 0) return this
        val mutable = orderedTargetIds.toMutableList()
        val moved = mutable.removeAt(index)
        mutable.add(index - 1, moved)
        return copy(orderedTargetIds = mutable)
    }

    /** [targetId] を1つ下へ移す。すでに末尾なら変わらない。 */
    fun moveDown(targetId: String): ConnectionPriority {
        val index = orderedTargetIds.indexOfFirst { MacAddress.sameDevice(it, targetId) }
        if (index < 0 || index >= orderedTargetIds.lastIndex) return this
        val mutable = orderedTargetIds.toMutableList()
        val moved = mutable.removeAt(index)
        mutable.add(index + 1, moved)
        return copy(orderedTargetIds = mutable)
    }

    /** 一覧に無い ID を取り除く（端末を削除した場合の掃除）。 */
    fun retain(existingTargetIds: List<String>): ConnectionPriority {
        val retained = orderedTargetIds.filter { id ->
            existingTargetIds.any { MacAddress.sameDevice(it, id) }
        }
        return if (retained.size == orderedTargetIds.size) this else copy(orderedTargetIds = retained)
    }

    /**
     * 実際に存在する端末を優先順に並べる。
     *
     * 優先順位が未設定の端末は、一覧の並び順を保ったまま後ろへ回す。
     */
    fun arrange(existingTargetIds: List<String>): List<String> {
        val ranked = orderedTargetIds.filter { id ->
            existingTargetIds.any { MacAddress.sameDevice(it, id) }
        }
        val unranked = existingTargetIds.filter { id ->
            ranked.none { MacAddress.sameDevice(it, id) }
        }
        return ranked + unranked
    }

    companion object {
        /** 優先順位が未設定の端末に返す値。 */
        const val UNRANKED: Int = Int.MAX_VALUE
    }
}

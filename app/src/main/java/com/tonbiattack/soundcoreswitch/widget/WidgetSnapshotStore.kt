package com.tonbiattack.soundcoreswitch.widget

import android.content.Context
import com.tonbiattack.soundcoreswitch.presentation.WidgetSnapshot
import com.tonbiattack.soundcoreswitch.presentation.WidgetSnapshotCodec

/**
 * ウィジェット用の状態を端末内へ保存する。
 *
 * アプリを操作したときの取得結果だけを書き換える。定期的に更新する仕組みは
 * 持たない（常駐・定期通信を避ける）。保存先はアプリ専用の SharedPreferences で、
 * 外部へは送らない。
 */
object WidgetSnapshotStore {

    private const val PREFERENCES_NAME = "widget_snapshot"
    private const val KEY_SNAPSHOT = "snapshot"

    /** 保存する。書き込みに失敗しても画面の動作は止めない。 */
    fun save(context: Context, snapshot: WidgetSnapshot) {
        runCatching {
            preferences(context)
                .edit()
                .putString(KEY_SNAPSHOT, WidgetSnapshotCodec.encode(snapshot))
                .apply()
        }
    }

    /** 読み込む。未保存・壊れている場合は null。 */
    fun load(context: Context): WidgetSnapshot? =
        runCatching {
            preferences(context).getString(KEY_SNAPSHOT, null)
                ?.let(WidgetSnapshotCodec::decode)
        }.getOrNull()

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
}

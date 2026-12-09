package com.tonbiattack.soundcoreswitch.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.tonbiattack.soundcoreswitch.MainActivity
import com.tonbiattack.soundcoreswitch.R
import com.tonbiattack.soundcoreswitch.presentation.WidgetSnapshot

/**
 * 接続先を出し、タップで切り替えるウィジェット（Issue #54）。
 *
 * 表示するのは**アプリで最後に取得できた状態**で、必ず「◯分前」を併記する。
 * 常駐や定期通信はしない（古い情報を最新と誤認させないため）。
 *
 * 行のタップはアプリを開いてから切り替える。ウィジェット単体で通信すると
 * 受信の時間制限に当たり、途中で切られる可能性があるため。
 * アプリ側で一覧を取り直してから切り替えるので、古い一覧で誤操作しない。
 */
class SwitchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {

        /** 行をタップしたときに渡す接続先 ID のキー。 */
        const val EXTRA_TARGET_ID = "com.tonbiattack.soundcoreswitch.extra.TARGET_ID"

        /** ウィジェットの行（行のコンテナ、名前、状態）。 */
        private data class Row(val container: Int, val name: Int, val state: Int)

        private val ROWS = listOf(
            Row(R.id.widget_row1, R.id.widget_row1_name, R.id.widget_row1_state),
            Row(R.id.widget_row2, R.id.widget_row2_name, R.id.widget_row2_state),
            Row(R.id.widget_row3, R.id.widget_row3_name, R.id.widget_row3_state),
            Row(R.id.widget_row4, R.id.widget_row4_name, R.id.widget_row4_state),
        )

        /** すべてのウィジェットを最新の保存内容で描き直す。 */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, SwitchWidgetProvider::class.java),
            )
            ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
        }

        /** ウィジェット1つ分の表示を作る。 */
        fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_switch)
            val snapshot = WidgetSnapshotStore.load(context)
            val now = System.currentTimeMillis()

            if (snapshot == null) {
                views.setTextViewText(
                    R.id.widget_header,
                    "状態は未取得です（アプリを開いて更新してください）",
                )
                ROWS.forEach { views.setViewVisibility(it.container, View.GONE) }
                views.setTextViewText(R.id.widget_footer, "タップでアプリを開きます")
                views.setOnClickPendingIntent(R.id.widget_header, openApp(context, 0, null))
                return views
            }

            val earbuds = snapshot.earbudsName ?: "イヤホン未選択"
            views.setTextViewText(
                R.id.widget_header,
                "接続中: $earbuds（${snapshot.ageLabel(now)}）",
            )
            views.setOnClickPendingIntent(R.id.widget_header, openApp(context, 0, null))

            ROWS.forEachIndexed { index, row ->
                val target = snapshot.targets.getOrNull(index)
                if (target == null) {
                    views.setViewVisibility(row.container, View.GONE)
                    return@forEachIndexed
                }
                views.setViewVisibility(row.container, View.VISIBLE)
                views.setTextViewText(row.name, target.name)
                views.setTextViewText(row.state, stateLabel(target))
                views.setOnClickPendingIntent(
                    row.container,
                    openApp(context, index + 1, target.id),
                )
            }
            views.setTextViewText(R.id.widget_footer, "タップで切り替えます（アプリが開きます）")
            return views
        }

        private fun stateLabel(target: WidgetSnapshot.WidgetTarget): String = when {
            target.connected -> "接続中"
            target.protected -> "保護"
            else -> "切断中"
        }

        private fun openApp(context: Context, requestCode: Int, targetId: String?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (targetId != null) putExtra(EXTRA_TARGET_ID, targetId)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

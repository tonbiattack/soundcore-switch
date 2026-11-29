package com.tonbiattack.soundcoreswitch.desktop.tray

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.rememberTrayState
import com.tonbiattack.soundcoreswitch.desktop.platform.DesktopContainer
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.presentation.AppUiState
import com.tonbiattack.soundcoreswitch.presentation.AppViewModel
import com.tonbiattack.soundcoreswitch.presentation.toMessage
import kotlinx.coroutines.CoroutineScope
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.imageio.ImageIO

/**
 * システムトレイから接続先を切り替える。
 *
 * メインウィンドウを開かずに操作できるようにする。常駐しても
 * **不要な Bluetooth ポーリングは行わない**（メニューを開いたときの状態をそのまま使う）。
 *
 * 接続先一覧は保存しない（Issue #45）。そのため、メニューに出る一覧は
 * 「最後に実機から取得した時点」のものである。古い可能性を隠さないよう、
 * 取得時刻を必ず併記する。また、切り替えは
 * [AppViewModel.switchTo] が**送る前に実機から取り直して対象の存在を確認する**ため、
 * 表示が古くても、消えた接続先へ切り替えを送ることはない。
 *
 * 切り替えは既存の [com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase]
 * を経由するため、安全性（成功の確定は状態の再取得で行う）は画面と同じ。
 *
 * @param container 依存のまとまり。
 * @param scope アプリのスコープ。
 * @param viewModel 画面と共有する ViewModel。切り替えはここを通す。
 * @param state 現在の画面状態（ViewModel と共有）。
 * @param onShowWindow メインウィンドウを表示する。
 * @param onExit アプリを終了する。
 */
@Composable
fun ApplicationScope.AppTray(
    container: DesktopContainer,
    scope: CoroutineScope,
    viewModel: AppViewModel,
    state: AppUiState,
    onShowWindow: () -> Unit,
    onExit: () -> Unit,
) {
    val trayState: TrayState = rememberTrayState()

    Tray(
        icon = rememberTrayIcon(),
        state = trayState,
        tooltip = "Soundcore Switch",
        onAction = onShowWindow,
        menu = {
            when (val targets = state.targets) {
                TargetsUiState.Loading -> {
                    Item("接続先を取得しています…", onClick = {}, enabled = false)
                }

                is TargetsUiState.Unavailable -> {
                    val message = targets.reason.toMessage()
                    Item(message.title, onClick = onShowWindow, enabled = true)
                    Item("画面を開いて再試行", onClick = onShowWindow)
                }

                is TargetsUiState.Ready -> {
                    val list = targets.snapshot.targets
                    if (list.isEmpty()) {
                        Item("接続先を取得できません", onClick = onShowWindow)
                    } else {
                        val connected = list.filter { it.status == ConnectionStatus.CONNECTED }
                        val others = list.filter { it.status != ConnectionStatus.CONNECTED }

                        if (connected.isNotEmpty()) {
                            Item("接続中", onClick = {}, enabled = false)
                            connected.forEach { target ->
                                Item(
                                    text = "  ${target.displayName}",
                                    onClick = { switchFromTray(viewModel, target) },
                                    enabled = state.canSwitch,
                                )
                            }
                            Separator()
                        }
                        if (others.isNotEmpty()) {
                            Item("切り替え先", onClick = {}, enabled = false)
                            others.forEach { target ->
                                Item(
                                    text = "  ${target.displayName}",
                                    onClick = { switchFromTray(viewModel, target) },
                                    enabled = state.canSwitch,
                                )
                            }
                        }
                    }
                    // 表示は取得した時点のもの。古い可能性を隠さない。
                    Item(
                        text = "最終更新: ${formatObservedAt(targets.snapshot.observedAt)}",
                        onClick = {},
                        enabled = false,
                    )
                }
            }

            Separator()
            Item("最新の状態を取得", onClick = { viewModel.refresh() })
            Item("画面を開く", onClick = onShowWindow)
            Separator()
            Item("終了", onClick = onExit)
        },
    )
}

/**
 * トレイから切り替える。
 *
 * **画面と同じ ViewModel を通す。** 直接ユースケースを呼ぶと、
 * 二重送信の防止（`canSwitch`）と状態の反映が効かず、
 * 画面とトレイから同時に操作したときに切り替えが競合する。
 *
 * 送る前の最新状態の確認と、送った後の成否の確定は ViewModel 側で行う。
 */
private fun switchFromTray(
    viewModel: AppViewModel,
    target: MultipointTarget,
) {
    viewModel.switchTo(target)
}

/** 取得時刻をメニュー用の時刻表記にする。 */
private fun formatObservedAt(epochMillis: Long): String = runCatching {
    DateTimeFormatter.ofPattern("HH:mm:ss").format(
        Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()),
    )
}.getOrDefault("不明")

/** トレイのアイコン。読み込めなければ単色の四角で代替する（起動を止めない）。 */
@Composable
private fun rememberTrayIcon(): androidx.compose.ui.graphics.painter.Painter {
    val loaded = runCatching {
        val image = object {}.javaClass.getResourceAsStream("/icon.ico")?.use {
            ImageIO.read(it)
        } ?: return@runCatching null
        BitmapPainter(image.toComposeImageBitmap())
    }.getOrNull()

    return loaded ?: rememberFallbackIcon()
}

/** アイコンが読めないときの代替。テーマ色の四角を描く。 */
@Composable
private fun rememberFallbackIcon(): androidx.compose.ui.graphics.painter.Painter {
    val size = 32
    val image = java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.color = java.awt.Color(0x2F, 0x5D, 0x62)
    g.fillRect(0, 0, size, size)
    g.color = java.awt.Color(0xF7, 0xFA, 0xFA)
    g.fillOval(10, 10, 12, 12)
    g.dispose()
    return BitmapPainter(image.toComposeImageBitmap())
}

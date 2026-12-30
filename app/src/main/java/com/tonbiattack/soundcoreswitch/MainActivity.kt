package com.tonbiattack.soundcoreswitch

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.platform.ServiceLocator
import com.tonbiattack.soundcoreswitch.presentation.AppViewModel
import com.tonbiattack.soundcoreswitch.presentation.WidgetSnapshot
import com.tonbiattack.soundcoreswitch.ui.AppRoute
import com.tonbiattack.soundcoreswitch.ui.theme.SoundcoreSwitchTheme
import com.tonbiattack.soundcoreswitch.widget.SwitchWidgetProvider
import com.tonbiattack.soundcoreswitch.widget.WidgetSnapshotStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 唯一の Activity。
 *
 * 画面遷移を持たないため、1つの Activity に1つの Composable を載せるだけにする
 * （仕様書 §5「画面遷移を最小化」）。
 *
 * ViewModel は [ServiceLocator] から取得する。依存の組み立ては
 * [com.tonbiattack.soundcoreswitch.SoundcoreSwitchApp] が済ませている。
 *
 * 取得できた接続先は [WidgetSnapshotStore] へ保存し、ウィジェットとタイルに
 * 最後の状態として表示する（Issue #54）。保存するのは取得できたときだけで、
 * 失敗時は前回の内容を上書きしない。
 */
class MainActivity : ComponentActivity() {

    /** 画面の状態。ウィジェットから再度開かれたときに使う。 */
    private var appViewModel: AppViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val viewModel = ServiceLocator.createAppViewModel(lifecycleScope)
        appViewModel = viewModel
        // ウィジェットの行から開かれた場合、切り替える接続先 ID が入っている。
        val requestedTargetId = intent?.getStringExtra(SwitchWidgetProvider.EXTRA_TARGET_ID)

        // 一覧を取得できたときだけ保存する。取れなかったときは前回の内容を残す。
        lifecycleScope.launch {
            viewModel.state.collect { state ->
                try {
                    val device = state.selectedDevice ?: return@collect
                    val ready = state.targets as? TargetsUiState.Ready ?: return@collect
                    val snapshot = WidgetSnapshot(
                        earbudsName = device.displayName,
                        earbudsAddress = device.address,
                        targets = ready.snapshot.targets.map { target ->
                            WidgetSnapshot.WidgetTarget(
                                id = target.id,
                                name = target.displayName,
                                connected = target.status == ConnectionStatus.CONNECTED,
                                protected = target.id in state.protectedTargetIds,
                            )
                        },
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                    WidgetSnapshotStore.save(this@MainActivity, snapshot)
                    SwitchWidgetProvider.refreshAll(this@MainActivity)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // ウィジェット更新の失敗でアプリ本体を落とさない。
                    // 画面の状態表示には影響しない。
                }
            }
        }

        setContent {
            SoundcoreSwitchTheme {
                AppRoute(viewModel, initialTargetId = requestedTargetId)
            }
        }
    }

    /**
     * アプリを開いたままウィジェットの行をタップした場合。
     *
     * CLEAR_TOP で既存の画面が再利用されるため、`onCreate` では受け取れない。
     * ここで受け取って切り替える（端末の検出が済んでいればすぐ動く）。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val targetId = intent.getStringExtra(SwitchWidgetProvider.EXTRA_TARGET_ID) ?: return
        appViewModel?.switchToTargetById(targetId)
    }
}

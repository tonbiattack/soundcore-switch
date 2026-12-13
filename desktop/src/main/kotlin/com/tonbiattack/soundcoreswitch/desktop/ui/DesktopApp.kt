package com.tonbiattack.soundcoreswitch.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.tonbiattack.soundcoreswitch.domain.model.Hotkey
import com.tonbiattack.soundcoreswitch.domain.model.SwitchPreset
import com.tonbiattack.soundcoreswitch.desktop.platform.DesktopContainer
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.model.AutoSwitchSettings
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.SupportLevel
import com.tonbiattack.soundcoreswitch.domain.model.SwitchUiState
import com.tonbiattack.soundcoreswitch.domain.model.TargetSnapshot
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.presentation.AppUiState
import com.tonbiattack.soundcoreswitch.presentation.AppViewModel
import com.tonbiattack.soundcoreswitch.presentation.FailureMessage
import com.tonbiattack.soundcoreswitch.presentation.AutoSwitchStatus
import com.tonbiattack.soundcoreswitch.presentation.toMessage
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchSkipReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/**
 * Windows 版の唯一の画面。
 *
 * Android 版（`app/src/main/java/.../ui/AppScreen.kt`）と同じ構成を1画面で実装する。
 * 画面遷移と確認ダイアログを持たない（仕様書 §5「画面遷移・ローディング・
 * 確認ダイアログを最小化」）。
 *
 * Windows には実行時権限の概念が無いため、権限要求ボタンだけは出さない。
 * それ以外の文言・並びは Android 版と揃える。
 *
 * @param container 依存のまとまり。ViewModel の生成に使う。
 * @param scope 画面のライフサイクルに紐づくスコープ。
 */
@Composable
fun DesktopApp(
    container: DesktopContainer,
    scope: CoroutineScope,
    viewModel: AppViewModel,
) {
    val state by viewModel.state.collectAsState()

    // 表示時と、ほかのアプリから戻ってきてウィンドウが前面になったときに取り直す。
    //
    // 接続先一覧は保存しないため、画面を開きっぱなしにしていると表示は古くなる。
    // Android 版の `repeatOnLifecycle(RESUMED)` に相当する契機をここで作る。
    // `isWindowFocused` はスナップショット状態なので、変化すると再コンポーズされる。
    val windowInfo = LocalWindowInfo.current
    val windowFocused = windowInfo.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (windowFocused) viewModel.start()
    }

    DesktopTheme {
        Scaffold { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Soundcore Switch",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(12.dp))

                // 更新中は控えめなバーだけ出す。全画面ローディングは体感速度を損なう。
                if (state.isRefreshing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                }

                BluetoothBanner(availability = state.bluetooth)

                DeviceSelector(
                    devices = state.devices,
                    selected = state.selectedDevice,
                    onSelect = viewModel::selectDevice,
                    onRefresh = viewModel::refresh,
                )

                // 切り替え結果は一覧より上に出す。一覧の下に置くと、
                // 接続先が多いときに画面外へ押し出されて結果が見えなくなる。
                SwitchResultBar(
                    switch = state.switch,
                    bluetooth = state.bluetooth,
                    onDismiss = viewModel::dismissSwitchResult,
                )

                Spacer(Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "接続先",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(8.dp))

                TargetsSection(
                    state = state,
                    onSetConnected = viewModel::setTargetConnected,
                    onRefresh = viewModel::refresh,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onToggleProtection = viewModel::toggleProtection,
                    onMovePriority = viewModel::movePriority,
                    onSetAutoSwitchEnabled = viewModel::setAutoSwitchEnabled,
                    onSetAutoPaused = viewModel::setAutoPaused,
                )

                Spacer(Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                HotkeySection(
                    state = state,
                    onAdd = viewModel::setPreset,
                    onRemove = viewModel::removePreset,
                )

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** Bluetooth が使えないときだけ出す案内。 */
@Composable
private fun BluetoothBanner(availability: BluetoothAvailability) {
    if (availability == BluetoothAvailability.Ready) return

    val (title, detail) = when (availability) {
        BluetoothAvailability.Off -> "Bluetoothがオフです" to
            "Windowsの設定からBluetoothをオンにしてください。"
        // Windows では権限の概念が無いが、契約上あり得るため文言は用意する。
        BluetoothAvailability.PermissionDenied -> "Bluetoothの権限がありません" to
            "Windowsの設定でBluetoothの利用が許可されているか確認してください。"
        BluetoothAvailability.NotSupported -> "この端末はBluetoothに対応していません" to
            "Bluetoothアダプタを接続してから、もう一度お試しください。"
        is BluetoothAvailability.Unknown -> "Bluetoothの状態を確認できませんでした" to
            "Bluetoothアダプタを確認してから、もう一度お試しください。"
        BluetoothAvailability.Ready -> return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
}

/**
 * イヤホンの選択行。
 *
 * 横並びのチップにすると、名前が長い機種で見切れる（Android 版で確認）。
 * 同名の機種を複数ペアリングしている場合も区別しづらいため、
 * 1台1行の縦並びにして名前を省略しない。
 *
 * ただし台数が多いと接続先の一覧が押し下げられるため、
 * 選択中の1台だけ常に表示し、残りは折りたたむ。
 */
@Composable
private fun DeviceSelector(
    devices: List<EarbudsDevice>,
    selected: EarbudsDevice?,
    onSelect: (EarbudsDevice) -> Unit,
    onRefresh: () -> Unit,
) {
    if (devices.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Soundcoreイヤホンが見つかりません",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRefresh) { Text("再検出") }
        }
        return
    }

    // 選択中の機種を先頭に出す。未選択なら先頭の機種を代表として出す。
    val current = selected ?: devices.first()
    val others = devices.filter { it.address != current.address }
    var expanded by remember { mutableStateOf(false) }

    // イヤホンが1台だけなら選ぶ必要が無いので、行を出さずに済ませる。
    if (others.isEmpty()) {
        DeviceRow(device = current, selected = true, onSelect = onSelect)
        return
    }

    // 複数台ある場合も、選択中の1台だけを常時表示する。
    // 展開すると一覧が押し下げられて接続先が選びにくくなるため、
    // 展開はドロップダウン（重ねて表示）にし、下の一覧を動かさない。
    Box(Modifier.fillMaxWidth()) {
        DeviceRow(
            device = current,
            selected = true,
            onSelect = { expanded = true },
            trailing = {
                Text(
                    text = if (expanded) "▲" else "▼",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.fillMaxWidth(0.92f),
        ) {
            others.forEach { device ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = device.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = device.connection.label(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = {
                        StatusDot(
                            status = device.connection,
                            contentDescription = device.connection.label(),
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(device)
                    },
                )
            }
        }
    }
}

/** イヤホン1台ぶんの選択行。名前は折り返して最後まで表示する。 */
@Composable
private fun DeviceRow(
    device: EarbudsDevice,
    selected: Boolean,
    onSelect: (EarbudsDevice) -> Unit,
    /** 行の右端に置く要素。展開できることを示す矢印など。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics {
                contentDescription = "${device.displayName} ${device.connection.label()}"
            },
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        onClick = { onSelect(device) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(
                status = device.connection,
                contentDescription = device.connection.label(),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                // 名前は省略せず折り返す。長い機種名でも最後まで読めるようにする。
                Text(
                    text = device.displayName,
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = device.connection.label(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val note = device.supportLevel.shortLabel()
                    if (note != null) {
                        Spacer(Modifier.width(8.dp))
                        Badge(text = note)
                    }
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            } else if (selected) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "選択中",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** 接続先セクション。状態ごとに出し分ける。 */
@Composable
private fun TargetsSection(
    state: AppUiState,
    onSetConnected: (MultipointTarget, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleProtection: (String) -> Unit,
    onMovePriority: (String, Boolean) -> Unit,
    onSetAutoSwitchEnabled: (Boolean) -> Unit,
    onSetAutoPaused: (Boolean) -> Unit,
) {
    // イヤホンが未選択のまま「読み込み中」を出し続けると、いつまでも待たせているように見える。
    // 先に何をすればよいかを伝える。
    if (state.selectedDevice == null) {
        Text(
            text = if (state.devices.isEmpty()) {
                "イヤホンが見つからないため、接続先を表示できません。"
            } else {
                "イヤホンを選択すると接続先が表示されます。"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // 設定はアプリ内に保存するため、一覧が取得できないときも操作できるようにする。
        AutoSwitchRow(
            autoSwitch = state.autoSwitch,
            status = state.autoSwitchStatus,
            isPaused = state.isAutoPaused,
            onSetEnabled = onSetAutoSwitchEnabled,
            onSetPaused = onSetAutoPaused,
        )
        Spacer(Modifier.height(8.dp))

        when (val targets = state.targets) {
        TargetsUiState.Loading -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "接続先を読み込んでいます",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        is TargetsUiState.Unavailable -> {
            val message = targets.reason.toMessage()
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        text = message.title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = message.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onRefresh) { Text("再試行") }
                }
            }
        }

        is TargetsUiState.Ready -> {
            TargetList(
                snapshot = targets.snapshot,
                canSwitch = state.canSwitch,
                switchState = state.switch,
                selectedDevice = state.selectedDevice,
                favoriteTargetIds = state.favoriteTargetIds,
                protectedTargetIds = state.protectedTargetIds,
                priority = state.priority,
                onSetConnected = onSetConnected,
                onRefresh = onRefresh,
                onToggleFavorite = onToggleFavorite,
                onToggleProtection = onToggleProtection,
                onMovePriority = onMovePriority,
            )
        }
        }
    }
}

/** 接続先の一覧。 */
@Composable
private fun TargetList(
    snapshot: TargetSnapshot,
    canSwitch: Boolean,
    switchState: SwitchUiState,
    selectedDevice: EarbudsDevice?,
    favoriteTargetIds: Set<String>,
    protectedTargetIds: Set<String>,
    priority: ConnectionPriority,
    onSetConnected: (MultipointTarget, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleProtection: (String) -> Unit,
    onMovePriority: (String, Boolean) -> Unit,
) {
    if (snapshot.targets.isEmpty()) {
        Text(
            text = "接続先が登録されていません",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        snapshot.targets.forEach { target ->
            TargetRow(
                target = target,
                enabled = canSwitch,
                inFlight = switchState is SwitchUiState.InFlight &&
                    switchState.targetId == target.id,
                isFavorite = target.id in favoriteTargetIds,
                isProtected = target.id in protectedTargetIds,
                priorityRank = priority.rankOf(target.id).takeIf { it != Int.MAX_VALUE },
                onSetConnected = onSetConnected,
                onToggleFavorite = onToggleFavorite,
                onToggleProtection = onToggleProtection,
                onMovePriority = onMovePriority,
            )
        }
        Spacer(Modifier.height(4.dp))
        LastUpdated(
            snapshot = snapshot,
            onRefresh = onRefresh,
            disabledReason = disabledReason(canSwitch, selectedDevice),
        )
    }
}

/** 自動切り替えの設定と状態。 */
@Composable
private fun AutoSwitchRow(
    autoSwitch: AutoSwitchSettings,
    status: AutoSwitchStatus,
    isPaused: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    onSetPaused: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "自動切り替え",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = status.describe(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (autoSwitch.enabled) {
                    TextButton(onClick = { onSetPaused(!isPaused) }) {
                        Text(if (isPaused) "再開" else "一時停止")
                    }
                }
                Switch(
                    checked = autoSwitch.enabled,
                    onCheckedChange = onSetEnabled,
                    modifier = Modifier.semantics { contentDescription = "自動切り替え" },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "接続先の ↑↓ で優先順位を並べ替えます（上ほど優先）。" +
                    "優先する端末が未接続で、接続に空きが無いときは、" +
                    "優先順位の低い端末を切断して切り替えます。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** [AutoSwitchStatus] を表示文言にする。 */
private fun AutoSwitchStatus.describe(): String = when (this) {
    AutoSwitchStatus.Inactive -> "オフ"
    AutoSwitchStatus.Idle -> "待機中"
    AutoSwitchStatus.Paused -> "一時停止中"
    is AutoSwitchStatus.Waiting -> reason.describe()
    is AutoSwitchStatus.Switched -> "$targetName に切り替えました"
    is AutoSwitchStatus.Failed -> "切り替えに失敗しました（${reason.toMessage().title}）"
}

/** [AutoSwitchSkipReason] を表示文言にする。 */
private fun AutoSwitchSkipReason.describe(): String = when (this) {
    AutoSwitchSkipReason.Disabled -> "オフ"
    AutoSwitchSkipReason.Paused -> "一時停止中"
    AutoSwitchSkipReason.ManualOverride -> "手動で切り替えたため、しばらく待機しています"
    AutoSwitchSkipReason.AudioPlaying -> "音声を再生中のため待機しています"
    AutoSwitchSkipReason.AudioInCall -> "通話中のため待機しています"
    AutoSwitchSkipReason.AudioUnknown -> "音声の状態を確認できないため待機しています"
    AutoSwitchSkipReason.CoolingDown -> "前回の失敗から待機しています"
    AutoSwitchSkipReason.AttemptsExhausted -> "失敗が続くため待機しています"
    AutoSwitchSkipReason.SelfUnknown -> "この端末を特定できないため待機しています"
    AutoSwitchSkipReason.NoSlotAvailable -> "切り替えできる接続先がありません"
    AutoSwitchSkipReason.NoConnectableTarget -> "切り替えできる接続先がありません（優先順位を設定してください）"
}

/** 接続先1件。 */
@Composable
private fun TargetRow(
    target: MultipointTarget,
    enabled: Boolean,
    inFlight: Boolean,
    isFavorite: Boolean,
    isProtected: Boolean,
    priorityRank: Int?,
    onSetConnected: (MultipointTarget, Boolean) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleProtection: (String) -> Unit,
    onMovePriority: (String, Boolean) -> Unit,
) {
    val isConnected = target.status == ConnectionStatus.CONNECTED
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "${target.displayName} ${target.status.label()}"
            },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    status = target.status,
                    contentDescription = target.status.label(),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = target.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (target.isThisDevice) {
                            Spacer(Modifier.width(6.dp))
                            Badge(text = "この端末")
                        }
                        if (isProtected) {
                            Spacer(Modifier.width(6.dp))
                            Badge(text = "保護")
                        }
                        if (priorityRank != null) {
                            Spacer(Modifier.width(6.dp))
                            Badge(text = "優先${priorityRank + 1}")
                        }
                    }
                    Text(
                        text = target.status.label(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isConnected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (inFlight) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    // 純正アプリと同じく、接続中かどうかをチェックで切り替える。
                    Switch(
                        checked = isConnected,
                        onCheckedChange = { onSetConnected(target, it) },
                        enabled = enabled,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 補助操作（優先順位・お気に入り・保護）は2段目にまとめる。
                Spacer(Modifier.weight(1f))
                IconToggle(
                    checked = false,
                    contentDescription = "${target.displayName} の優先順位を上げる",
                    label = "↑",
                    onClick = { onMovePriority(target.id, true) },
                )
                IconToggle(
                    checked = false,
                    contentDescription = "${target.displayName} の優先順位を下げる",
                    label = "↓",
                    onClick = { onMovePriority(target.id, false) },
                )
                IconToggle(
                    checked = isFavorite,
                    contentDescription = if (isFavorite) {
                        "${target.displayName} をお気に入りから外す"
                    } else {
                        "${target.displayName} をお気に入りに追加"
                    },
                    label = if (isFavorite) "★" else "☆",
                    onClick = { onToggleFavorite(target.id) },
                )
                IconToggle(
                    checked = isProtected,
                    contentDescription = if (isProtected) {
                        "${target.displayName} の保護を解除"
                    } else {
                        "${target.displayName} を保護（自動切断しない）"
                    },
                    label = if (isProtected) "🔒" else "🔓",
                    onClick = { onToggleProtection(target.id) },
                )
            }
        }
    }
}

/**
 * 小さな切り替えボタン。
 *
 * アイコンライブラリを増やさないため、文字（★/☆、🔒/🔓）で表現する。
 * タップ領域は 48dp 以上を確保する。
 */
@Composable
private fun IconToggle(
    checked: Boolean,
    contentDescription: String,
    label: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (checked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** 小さなラベル。 */
@Composable
private fun Badge(text: String) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 接続状態を表す丸。色だけに頼らないよう、必ずテキストを併記する。 */
@Composable
private fun StatusDot(status: ConnectionStatus, contentDescription: String) {
    val color = when (status) {
        ConnectionStatus.CONNECTED -> StatusColors.Connected
        ConnectionStatus.DISCONNECTED -> StatusColors.Disconnected
        ConnectionStatus.UNKNOWN -> StatusColors.Unknown
    }
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color = color, shape = CircleShape)
            .semantics { this.contentDescription = contentDescription },
    )
}

/**
 * 最終更新と再取得。
 *
 * 表示中の一覧は実機から取得した時点のもの。時間が経てば変わり得るため、
 * 経過時間を必ず併記し、再取得できるようにする（仕様書 §5）。
 */
@Composable
private fun LastUpdated(
    snapshot: TargetSnapshot,
    onRefresh: () -> Unit,
    disabledReason: String?,
) {
    // 経過時間の表示を更新する。1秒ごとに再コンポーズする必要はない。
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snapshot.observedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(5_000)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        val elapsed = ((now - snapshot.observedAt) / 1000).coerceAtLeast(0)
        Text(
            text = "最終更新: ${elapsed}秒前",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (disabledReason != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = disabledReason,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onRefresh) { Text("更新") }
    }
}

/** 切り替え結果の表示。 */
@Composable
private fun SwitchResultBar(
    switch: SwitchUiState,
    bluetooth: BluetoothAvailability,
    onDismiss: () -> Unit,
) {
    val message: FailureMessage? = when (switch) {
        is SwitchUiState.Failed -> switch.reason.toMessage()
        else -> null
    }
    val success = switch as? SwitchUiState.Succeeded
    val successName = success?.targetName

    if (message == null && successName == null) return

    Spacer(Modifier.height(8.dp))
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (message != null) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            },
        ),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = if (message != null) {
                    message.title
                } else {
                    buildString {
                        append(successName)
                        append(" に切り替えました")
                        val millis = success?.elapsedMillis ?: 0L
                        if (millis > 0) {
                            append("（")
                            append("%.1f".format(java.util.Locale.ROOT, millis / 1000.0))
                            append("秒・維持確認済み）")
                        }
                    }
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (message != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = message.detail,
                    style = MaterialTheme.typography.bodySmall,
                )
                // 失敗したとき、Bluetooth がオンかオフか分からないと原因を切り分けられない。
                // 状態を必ず併記する。
                Spacer(Modifier.height(8.dp))
                BluetoothStatusLine(availability = bluetooth)
            }
            TextButton(onClick = onDismiss) { Text("閉じる") }
        }
    }
}

/**
 * Bluetooth の現在の状態を1行で示す。
 *
 * 失敗の原因が「Bluetooth がオフ」なのか「イヤホン側の問題」なのかを
 * 利用者が切り分けられるようにする。
 */
@Composable
private fun BluetoothStatusLine(availability: BluetoothAvailability) {
    val (label, color) = when (availability) {
        BluetoothAvailability.Ready ->
            "Bluetooth: オン" to MaterialTheme.colorScheme.onSurfaceVariant
        BluetoothAvailability.Off ->
            "Bluetooth: オフ" to MaterialTheme.colorScheme.error
        BluetoothAvailability.PermissionDenied ->
            "Bluetooth: 権限がありません" to MaterialTheme.colorScheme.error
        BluetoothAvailability.NotSupported ->
            "Bluetooth: この端末は非対応" to MaterialTheme.colorScheme.error
        is BluetoothAvailability.Unknown ->
            "Bluetooth: 状態を確認できません" to MaterialTheme.colorScheme.error
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = color,
    )
}

/** 切り替えが無効な理由。押せない理由を必ず伝える。 */
private fun disabledReason(canSwitch: Boolean, device: EarbudsDevice?): String? {
    if (canSwitch) return null
    if (device == null) return "イヤホンを選択してください。"
    return when (device.supportLevel) {
        SupportLevel.SUPPORTED -> "イヤホンが接続されていないため、切り替えできません。"
        SupportLevel.PARTIAL -> "この機種は接続状態の表示のみ対応しています。"
        SupportLevel.UNSUPPORTED -> "この機種は対応していません。"
        SupportLevel.UNKNOWN -> "この機種は実機での動作確認が完了していないため、切り替えできません。"
    }
}

/** 接続状態の表示文言。不明を切断中と書かない。 */
private fun ConnectionStatus.label(): String = when (this) {
    ConnectionStatus.CONNECTED -> "接続中"
    ConnectionStatus.DISCONNECTED -> "切断中"
    ConnectionStatus.UNKNOWN -> "不明"
}

/** 対応レベルの短いラベル。対応済みなら何も出さない。 */
private fun SupportLevel.shortLabel(): String? = when (this) {
    SupportLevel.SUPPORTED -> null
    SupportLevel.PARTIAL -> "一部対応"
    SupportLevel.UNSUPPORTED -> "未対応"
    SupportLevel.UNKNOWN -> "未検証"
}

/**
 * ホットキーの設定（Issue #55）。
 *
 * 接続先を選び、キーを押して登録する。登録したキーはウィンドウを閉じても効く
 * （[com.tonbiattack.soundcoreswitch.desktop.platform.GlobalHotkeyManager]）。
 * 他のアプリと衝突した場合は、その行に理由を出す。
 */
@Composable
private fun HotkeySection(
    state: AppUiState,
    onAdd: (targetId: String, targetName: String, hotkey: Hotkey?) -> Unit,
    onRemove: (String) -> Unit,
) {
    val targets = (state.targets as? TargetsUiState.Ready)?.snapshot?.targets.orEmpty()
    var menuOpen by remember { mutableStateOf(false) }
    var targetId by remember { mutableStateOf<String?>(null) }
    var targetName by remember { mutableStateOf("") }
    var captured by remember { mutableStateOf<Hotkey?>(null) }
    var capturing by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(capturing) {
        if (capturing) focusRequester.requestFocus()
    }

    Text(text = "ホットキー", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        text = "登録したキーで接続先を切り替えます。ウィンドウを閉じても有効です。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1.2f)) {
            TextButton(onClick = { menuOpen = true }, enabled = targets.isNotEmpty()) {
                Text(targetName.ifBlank { "接続先を選択" })
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                targets.forEach { target ->
                    DropdownMenuItem(
                        text = { Text(target.displayName) },
                        onClick = {
                            targetId = target.id
                            targetName = target.displayName
                            menuOpen = false
                        },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { capturing = it.isFocused }
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (event.key == Key.Escape) return@onPreviewKeyEvent false
                    val hotkey = HotkeyMapping.fromEvent(event) ?: return@onPreviewKeyEvent false
                    captured = hotkey
                    true
                }
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                .clickable { focusRequester.requestFocus() }
                .padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            Text(
                text = captured?.label ?: if (capturing) "キーを押してください" else "クリックしてキーを押す",
                style = MaterialTheme.typography.bodyMedium,
                color = if (captured == null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }

        TextButton(
            onClick = {
                val id = targetId ?: return@TextButton
                onAdd(id, targetName, captured)
                captured = null
            },
            enabled = targetId != null && captured != null,
        ) {
            Text("追加")
        }
    }

    if (state.presets.isEmpty()) {
        Text(
            text = "まだ登録がありません。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        return
    }

    state.presets.forEach { preset ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${preset.hotkey?.label ?: "未設定"}  ${preset.targetName}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                preset.hotkeyUseHint(state)?.let { Text(text = it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                state.presetIssues[preset.key]?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            TextButton(onClick = { onRemove(preset.key) }) { Text("削除") }
        }
    }
}

/** プリセットの説明（どのイヤホンのものか、いま接続中か）。 */
private fun SwitchPreset.hotkeyUseHint(state: AppUiState): String? {
    if (state.selectedDevice?.address?.equals(earbudsAddress, ignoreCase = true) == true) return null
    return "${earbudsName} 用"
}




package com.tonbiattack.soundcoreswitch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailability
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionPriority
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.SupportLevel
import com.tonbiattack.soundcoreswitch.domain.model.SwitchUiState
import com.tonbiattack.soundcoreswitch.domain.model.TargetSnapshot
import com.tonbiattack.soundcoreswitch.domain.model.TargetsUiState
import com.tonbiattack.soundcoreswitch.domain.usecase.AutoSwitchSkipReason
import com.tonbiattack.soundcoreswitch.presentation.AutoSwitchStatus
import com.tonbiattack.soundcoreswitch.presentation.toMessage
import com.tonbiattack.soundcoreswitch.presentation.AppUiState
import com.tonbiattack.soundcoreswitch.presentation.FailureMessage
import com.tonbiattack.soundcoreswitch.presentation.toMessage
import com.tonbiattack.soundcoreswitch.ui.theme.StatusColors
import kotlinx.coroutines.delay

/**
 * アプリの唯一の画面。
 *
 * 仕様書 §9 の想定画面を1画面で実装する。画面遷移と確認ダイアログを持たない
 * （仕様書 §5「画面遷移・ローディング・確認ダイアログを最小化」）。
 *
 * @param state 表示状態。
 * @param onSelectDevice イヤホンを選び直す。
 * @param onSetConnected 接続先の接続・切断を切り替える。
 * @param onRefresh 接続先一覧を再取得する。
 * @param onRequestPermission Bluetooth 権限を要求する。
 * @param onDismissSwitchResult 切り替え結果の表示を閉じる。
 * @param onToggleFavorite 接続先のお気に入りを切り替える。
 * @param onToggleProtection 接続先の保護（自動切断の禁止）を切り替える。
 * @param onMovePriority 接続先の優先順位を上下に動かす。
 * @param onSetAutoSwitchEnabled 自動切り替えの有効・無効を切り替える。
 * @param onSetAutoPaused 自動切り替えを一時停止・再開する。
 */
@Composable
fun AppScreen(
    state: AppUiState,
    onSelectDevice: (EarbudsDevice) -> Unit,
    onSetConnected: (MultipointTarget, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onDismissSwitchResult: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleProtection: (String) -> Unit,
    onMovePriority: (String, Boolean) -> Unit,
    onSetAutoSwitchEnabled: (Boolean) -> Unit,
    onSetAutoPaused: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Soundcore Switch",
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = "マルチポイント接続先の確認と切り替え",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))

            // 更新中は控えめなバーだけ出す。全画面ローディングは体感速度を損なう。
            if (state.isRefreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }

            BluetoothBanner(
                availability = state.bluetooth,
                onRequestPermission = onRequestPermission,
            )

            SectionLabel("イヤホン")
            DeviceSelector(
                devices = state.devices,
                selected = state.selectedDevice,
                onSelect = onSelectDevice,
                onRefresh = onRefresh,
            )

            Spacer(Modifier.height(20.dp))
            SectionLabel("接続先")

            // 切り替え結果は一覧より上に出す。一覧の下に置くと、
            // 画面外に押し出されて結果が見えなくなる。
            SwitchResultBar(
                switch = state.switch,
                bluetooth = state.bluetooth,
                onDismiss = onDismissSwitchResult,
            )

            TargetsSection(
                state = state,
                onSetConnected = onSetConnected,
                onRefresh = onRefresh,
                onToggleFavorite = onToggleFavorite,
                onToggleProtection = onToggleProtection,
                onMovePriority = onMovePriority,
            )

            Spacer(Modifier.height(20.dp))
            AutoSwitchPanel(
                state = state,
                onSetEnabled = onSetAutoSwitchEnabled,
                onSetPaused = onSetAutoPaused,
            )
            Spacer(Modifier.height(28.dp))
        }
    }
}

/**
 * 自動切り替えの設定と状態。
 *
 * 「切り替えない理由」を必ず文字で出す。理由が分からないと、
 * 設定が壊れた、あるいは動いていないと誤解される。
 */
@Composable
private fun AutoSwitchPanel(
    state: AppUiState,
    onSetEnabled: (Boolean) -> Unit,
    onSetPaused: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "自動切り替え",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = state.autoSwitchStatus.describe(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.autoSwitch.enabled,
                    onCheckedChange = onSetEnabled,
                )
            }
            if (state.autoSwitch.enabled) {
                TextButton(onClick = { onSetPaused(!state.isAutoPaused) }) {
                    Text(if (state.isAutoPaused) "再開" else "一時停止")
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "接続先の ↑↓ で優先順位を並べ替えます（上ほど優先）。" +
                    "優先する端末が未接続で、接続に空きが無いときは、" +
                    "優先順位の低い端末を切断して切り替えます。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 自動切り替えの状態を利用者向けの文にする。 */
private fun AutoSwitchStatus.describe(): String = when (this) {
    AutoSwitchStatus.Inactive -> "オフ"
    AutoSwitchStatus.Idle -> "待機中（切り替えの必要はありません）"
    AutoSwitchStatus.Paused -> "一時停止中"
    is AutoSwitchStatus.Switched -> "$targetName に切り替えました"
    is AutoSwitchStatus.Failed -> "切り替えに失敗しました（${reason.toMessage().title}）"
    is AutoSwitchStatus.Waiting -> reason.describe()
}

/** 待機理由を利用者向けの文にする。 */
private fun AutoSwitchSkipReason.describe(): String = when (this) {
    AutoSwitchSkipReason.Disabled -> "オフ"
    AutoSwitchSkipReason.Paused -> "一時停止中"
    AutoSwitchSkipReason.ManualOverride -> "手動で切り替えたため、しばらく待機しています"
    AutoSwitchSkipReason.AudioPlaying -> "再生中は切り替えません"
    AutoSwitchSkipReason.AudioInCall -> "通話中は切り替えません"
    AutoSwitchSkipReason.AudioUnknown -> "音声の状態を確認できないため待機しています"
    AutoSwitchSkipReason.CoolingDown -> "前回の失敗から間を空けています"
    AutoSwitchSkipReason.AttemptsExhausted -> "失敗が続いたため停止しています"
    AutoSwitchSkipReason.SelfUnknown -> "この端末を特定できないため切り替えません"
    AutoSwitchSkipReason.NoSlotAvailable -> "切断してよい接続先がありません"
    AutoSwitchSkipReason.NoConnectableTarget -> "切り替え先が見つかりません"
}

/** Bluetooth が使えないときだけ出す案内。 */
@Composable
private fun BluetoothBanner(
    availability: BluetoothAvailability,
    onRequestPermission: () -> Unit,
) {
    if (availability == BluetoothAvailability.Ready) return

    val (title, detail) = when (availability) {
        BluetoothAvailability.Off -> "Bluetoothがオフです" to
            "端末の設定からBluetoothをオンにしてください。"
        BluetoothAvailability.PermissionDenied -> "Bluetoothの権限がありません" to
            "近くのデバイスへのアクセスを許可すると、イヤホンを検出できます。"
        BluetoothAvailability.NotSupported -> "この端末はBluetoothに対応していません" to
            "Bluetoothを搭載した端末でお試しください。"
        is BluetoothAvailability.Unknown -> "Bluetoothの状態を確認できませんでした" to
            "端末を再起動してから、もう一度お試しください。"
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
            if (availability == BluetoothAvailability.PermissionDenied) {
                Spacer(Modifier.height(4.dp))
                Button(onClick = onRequestPermission) {
                    Text("権限を許可")
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

/**
 * イヤホンの選択行。
 *
 * 横並びのチップにすると、名前が長い機種で見切れる（実機で確認）。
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
    var expanded by rememberSaveable { mutableStateOf(false) }

    // イヤホンが1台だけなら選ぶ必要が無いので、行を出さずに済ませる。
    // 画面の縦を接続先一覧に使える。
    if (others.isEmpty()) {
        DeviceRow(device = current, selected = true, onSelect = onSelect)
        return
    }

    // 複数台ある場合も、選択中の1台だけを常時表示する。
    // 展開すると一覧が押し下げられて接続先が選びにくくなるため、
    // 展開はドロップダウン（重ねて表示）にし、下の一覧を動かさない。
    //
    // DropdownMenu は「呼び出し元の直前のレイアウト位置」を基準に開く。
    // Box の中に入れると基準が Box の左上になり、行と重ならない。
    // 行の直後に置くことで、行のすぐ下に開く。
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
                            text = device.shortName(),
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

/** イヤホン1台ぶんの選択行。名前は折り返して最後まで表示する。 */
@Composable
private fun DeviceRow(
    device: EarbudsDevice,
    selected: Boolean,
    onSelect: (EarbudsDevice) -> Unit,
    /** 行の右端に置く要素。展開できることを示す矢印など。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    val containerColor = MaterialTheme.colorScheme.surface

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "${device.displayName} ${device.connection.label()}"
            },
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        onClick = { onSelect(device) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(
                status = device.connection,
                contentDescription = device.connection.label(),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                // 名前は省略せず折り返す。長い機種名でも最後まで読めるようにする。
                Text(
                    text = device.shortName(),
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = device.connection.label(),
                        style = MaterialTheme.typography.bodyMedium,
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

    // 画面全体が縦スクロールするため、ここでは LazyColumn を使わない。
    // 入れ子のスクロールは高さの制約が壊れてしまう。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
        Spacer(Modifier.height(2.dp))
        LastUpdated(
            snapshot = snapshot,
            onRefresh = onRefresh,
            disabledReason = disabledReason(canSwitch, selectedDevice),
        )
    }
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
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    status = target.status,
                    contentDescription = target.status.label(),
                )
                Spacer(Modifier.width(12.dp))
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
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isConnected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (inFlight) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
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
                // 補助操作（優先順位・お気に入り・保護）は2段目にまとめ、
                // 1段目は名前とチェックだけで読み取れるようにする。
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
                LockToggle(
                    locked = isProtected,
                    contentDescription = if (isProtected) {
                        "${target.displayName} の保護を解除"
                    } else {
                        "${target.displayName} を保護（自動切断しない）"
                    },
                    onClick = { onToggleProtection(target.id) },
                )
            }
        }
    }
}

/**
 * 保護の切り替え。
 *
 * 絵文字（🔒/🔓）は端末のフォントによって同じ鍵に見えることがあるため、
 * 図形で描き分ける。
 */
@Composable
private fun LockToggle(
    locked: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val color = if (locked) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val holeColor = MaterialTheme.colorScheme.surface
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Canvas(Modifier.size(22.dp)) {
            val w = size.width
            val h = size.height
            val bodyTop = h * 0.44f
            // 本体
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.16f, bodyTop),
                size = Size(w * 0.68f, h * 0.48f),
                cornerRadius = CornerRadius(w * 0.12f),
            )
            // 鍵穴
            drawCircle(
                color = holeColor,
                radius = w * 0.07f,
                center = Offset(w * 0.5f, bodyTop + h * 0.2f),
            )
            // シャックル。閉じているときは本体にまたがり、
            // 開いているときは右にずらして浮かせる。
            val shift = if (locked) 0f else w * 0.16f
            drawArc(
                color = color,
                startAngle = if (locked) 180f else 200f,
                sweepAngle = if (locked) 180f else 140f,
                useCenter = false,
                topLeft = Offset(w * 0.28f + shift, h * 0.14f),
                size = Size(w * 0.44f, h * 0.42f),
                style = Stroke(width = w * 0.09f, cap = StrokeCap.Round),
            )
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

/** セクションの見出し。純正アプリと同じく、太字の短いラベルで区切る。 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

/** 小さなラベル。 */
@Composable
private fun Badge(text: String) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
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

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val elapsed = ((now - snapshot.observedAt) / 1000).coerceAtLeast(0)
            Text(
                text = "最終更新: ${elapsed}秒前",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (disabledReason != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = disabledReason,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Button(
            onClick = onRefresh,
            shape = RoundedCornerShape(999.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 20.dp,
                vertical = 10.dp,
            ),
        ) {
            Text("最新の状態を取得")
        }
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
    val disconnected = switch as? SwitchUiState.Disconnected
    val disconnectedName = disconnected?.targetName

    if (message == null && successName == null && disconnectedName == null) return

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
                text = when {
                    message != null -> message.title
                    successName != null -> buildString {
                        append(successName)
                        append(" に切り替えました")
                        val millis = success?.elapsedMillis ?: 0L
                        if (millis > 0) {
                            append("（")
                            append("%.1f".format(java.util.Locale.ROOT, millis / 1000.0))
                            append("秒・維持確認済み）")
                        }
                    }
                    else -> buildString {
                        append(disconnectedName)
                        append(" を切断しました")
                        val millis = disconnected?.elapsedMillis ?: 0L
                        if (millis > 0) {
                            append("（")
                            append("%.1f".format(java.util.Locale.ROOT, millis / 1000.0))
                            append("秒・確認済み）")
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
        SupportLevel.SUPPORTED ->
            "イヤホンが接続されていないため、切り替えできません。"
        SupportLevel.PARTIAL -> "この機種は接続状態の表示のみ対応しています。"
        SupportLevel.UNSUPPORTED -> "この機種は対応していません。"
        SupportLevel.UNKNOWN -> "この機種は実機での動作確認が完了していないため、切り替えできません。"
    }
}
/** 接続状態の表示文言。不明を切断中と書かない。 */
/** 画面に出す機種名。純正アプリに合わせ、先頭のブランド名は落とす。 */
private fun EarbudsDevice.shortName(): String =
    displayName.removePrefix("soundcore ").removePrefix("Soundcore ").ifBlank { displayName }

/** 接続状態の文言。 */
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







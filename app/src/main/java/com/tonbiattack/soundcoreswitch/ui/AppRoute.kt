package com.tonbiattack.soundcoreswitch.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.tonbiattack.soundcoreswitch.presentation.AppViewModel

/**
 * 画面と [AppViewModel] をつなぐ。
 *
 * 権限要求はここで行う。要求する権限は Android バージョンで異なる（仕様書 §6
 * 「Bluetooth権限はAndroidバージョン別に最小限で要求する」）。
 * - Android 12 (API 31) 以降: `BLUETOOTH_CONNECT`
 * - それ未満: インストール時の権限で足りるため、実行時要求は不要
 *
 * @param viewModel 画面の状態を持つ ViewModel。
 * @param initialTargetId ウィジェットから指定された接続先 ID。
 *   端末の検出が済んでから、この ID へ切り替える。
 */
@Composable
fun AppRoute(viewModel: AppViewModel, initialTargetId: String? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // ウィジェットから渡された接続先。検出が済むまで待ってから1回だけ実行する。
    var pendingTargetId by remember(initialTargetId) { mutableStateOf(initialTargetId) }
    LaunchedEffect(pendingTargetId, state.devices) {
        val id = pendingTargetId ?: return@LaunchedEffect
        if (state.devices.isNotEmpty()) {
            pendingTargetId = null
            viewModel.switchToTargetById(id)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        // 1つでも拒否されたら権限不足として扱う。要求していない場合は空なので true。
        val granted = results.values.all { it }
        viewModel.onPermissionResult(granted)
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    // 画面が前面に戻るたびに状態を取り直す。
    //
    // LaunchedEffect(Unit) だけだと初回しか実行されず、バックグラウンドから
    // 戻ったときに古い一覧が残る（実機で「最新が反映されない」と見える原因）。
    // 純正アプリで接続先を変えた場合も、戻った時点で追従できる。
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.start()
        }
    }

    AppScreen(
        state = state,
        onSelectDevice = viewModel::selectDevice,
        onSetConnected = viewModel::setTargetConnected,
        onRefresh = viewModel::refresh,
        onRequestPermission = {
            val permissions = requiredPermissions()
            if (permissions.isEmpty()) {
                // 要求する権限が無い世代では、状態を確認し直すだけにする。
                viewModel.onPermissionResult(granted = true)
            } else {
                permissionLauncher.launch(permissions)
            }
        },
        onDismissSwitchResult = viewModel::dismissSwitchResult,
        onToggleFavorite = viewModel::toggleFavorite,
        onToggleProtection = viewModel::toggleProtection,
        onMovePriority = viewModel::movePriority,
        onSetAutoSwitchEnabled = viewModel::setAutoSwitchEnabled,
        onSetAutoPaused = viewModel::setAutoPaused,
    )
}

/** 実行時に要求すべき Bluetooth 権限。不要な世代では空配列。 */
private fun requiredPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        emptyArray()
    }

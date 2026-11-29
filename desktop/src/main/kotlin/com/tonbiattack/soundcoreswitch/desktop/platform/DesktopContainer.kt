package com.tonbiattack.soundcoreswitch.desktop.platform

import com.tonbiattack.soundcoreswitch.adapter.SoundcoreMultipointAdapter
import com.tonbiattack.soundcoreswitch.domain.adapter.BluetoothAvailabilityChecker
import com.tonbiattack.soundcoreswitch.domain.adapter.EarbudsScanner
import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapter
import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapterRegistry
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.ProtectionSettings
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.repository.ProtectionCache
import com.tonbiattack.soundcoreswitch.domain.repository.SettingsRepository
import com.tonbiattack.soundcoreswitch.domain.repository.TargetRepository
import com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase
import com.tonbiattack.soundcoreswitch.presentation.AppViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties

/**
 * アプリ全体で共有する依存のまとまり（Windows 版）。
 *
 * 手書き DI。ライブラリを増やさず、生成箇所をここ1か所に集約する
 * （Android 版 `ServiceLocator` と同じ構成）。
 *
 * 各プロパティはアプリ生存期間中有効なインスタンスである。
 *
 * 接続先一覧のキャッシュは持たない（Issue #45）。永続化するのは
 * お気に入り・保護設定・前回選択したイヤホンという**ユーザー設定だけ**である。
 *
 * @property bluetooth Bluetooth の利用可否判定。
 * @property scanner ペアリング済み端末からイヤホンを列挙する。
 * @property targetRepository 機種アダプタから接続先一覧を取得する口。
 * @property settings ユーザー設定の永続化。
 * @property registry 機種 ID からアダプタを引くレジストリ。
 * @property switchTarget 接続先切り替えのユースケース。
 */
class DesktopContainer {

    /** 保存先ディレクトリ。`%APPDATA%\SoundcoreSwitch\`。 */
    private val storageDir: File = defaultStorageDir()

    init {
        // 接続先キャッシュは廃止した（Issue #45）。読み書きは行わない。
        // 旧バージョンが残したファイルを消す。設定ファイルには触れない。
        runCatching {
            val legacy = File(storageDir, LEGACY_CACHE_FILE_NAME)
            if (legacy.isFile) legacy.delete()
        }
    }

    val bluetooth: BluetoothAvailabilityChecker = WindowsBluetoothAvailabilityChecker()

    val scanner: EarbudsScanner = WindowsEarbudsScanner(bluetooth)

    val settings: SettingsRepository =
        PropertiesSettingsRepository(File(storageDir, SETTINGS_FILE_NAME))

    /**
     * 保護設定のメモリキャッシュ。
     *
     * アダプタは切断候補を選ぶ際に同期的に参照する必要があるため、
     * DataStore（ここでは Properties）の内容をメモリに保持する。
     */
    val protectionCache: ProtectionCache = ProtectionCache(settings)

    /**
     * 機種 ID からアダプタを引くレジストリ。
     *
     * 実機検証が完了した機種だけを登録する。登録と
     * [com.tonbiattack.soundcoreswitch.domain.model.ModelCatalog] の対応レベルは
     * 必ず同時に更新すること（片方だけだと UI と実動作が食い違う）。
     *
     * トランスポートは機種に依存しない（ベンダー UUID は機種コードから組み立てる）。
     * そのため1つのインスタンスを全機種で共有する。
     */
    val registry: MultipointAdapterRegistry = run {
        val transport = SoundcoreRfcommTransport()
        // 接続上限に達したとき、この端末自身を切断しないために ID を渡す。
        // Windows の Bluetooth アドレスは取得しにくいため、名前で照合する。
        val thisDeviceId = { localBluetoothAddress() }
        val protection = { protectionCache.current() }
        DefaultMultipointAdapterRegistry(
            mapOf(
                // Liberty 4 NC (A3947)。
                SoundcoreMultipointAdapter.MODEL_ID to SoundcoreMultipointAdapter(
                    transport = transport,
                    thisDeviceIdProvider = thisDeviceId,
                    protectionProvider = protection,
                ),
                // Space A40 (A3936)。2026-11-17 に実機で一覧取得・切断・接続を確認。
                SoundcoreMultipointAdapter.SPACE_A40_MODEL_ID to SoundcoreMultipointAdapter(
                    transport = transport,
                    thisDeviceIdProvider = thisDeviceId,
                    protectionProvider = protection,
                ),
            ),
        )
    }

    val targetRepository: TargetRepository = DefaultTargetRepository(registry)

    val switchTarget: SwitchTargetUseCase = SwitchTargetUseCase(registry, bluetooth)

    /**
     * 画面用の [AppViewModel] を組み立てる。
     *
     * トレイと同じインスタンスを [com.tonbiattack.soundcoreswitch.desktop.Main] に渡す。
     * 状態を二重に持たないよう、生成はこの1か所だけにする。
     *
     * @param scope 画面のライフサイクルに紐づくスコープ。呼び出し側が管理する。
     */
    fun createViewModel(scope: CoroutineScope): AppViewModel = AppViewModel(
        scanner = scanner,
        targetRepository = targetRepository,
        settings = settings,
        switchTarget = switchTarget,
        bluetooth = bluetooth,
        scope = scope,
        // 保護設定はアダプタが同期的に参照するため、同じキャッシュを共有する。
        protectionCache = protectionCache,
    )

    /**
     * 保持しているリソースを解放する。
     *
     * ソケットは [SoundcoreRfcommTransport] が1回の通信ごとに閉じるため、
     * ここで明示的に閉じるものは無い。将来リソースを持つ実装を足したらここで解放する。
     */
    fun close() {
        // 現時点で解放が必要なリソースは無い。
    }

    /**
     * この PC の Bluetooth アドレス。
     *
     * 接続先一覧の ID と照合して「操作元の端末」を特定するために使う。
     * **名前ではなく MAC で判定する**（端末名は変更でき、同名もあり得るため）。
     *
     * Windows のローカル Bluetooth アドレスは Win32 API から取得しにくい。
     * 取得できなければ null を返し、呼び出し側は安全側（自動切断しない）に倒れる。
     */
    private fun localBluetoothAddress(): String? = runCatching {
        // レジストリからローカルラジオのアドレスを読む。
        // 取得できなければ null（安全側に倒れる）。
        val process = ProcessBuilder(
            "reg", "query",
            "HKLM\\SYSTEM\\CurrentControlSet\\Control\\Class\\{e0cbf06c-cd8b-4647-bb8a-263b43f0f974}\\{00000000-0000-0000-0000-000000000000}",
            "/v", "BluetoothAddress",
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        // 例: "    BluetoothAddress    REG_BINARY    54439D8AF4"
        val match = Regex("BluetoothAddress\\s+REG_BINARY\\s+([0-9A-Fa-f]+)").find(output)
        val hex = match?.groupValues?.get(1) ?: return null
        if (hex.length != 12) return null
        // リトルエンディアンで格納されているため、バイト単位で逆順にする。
        hex.chunked(2).reversed().joinToString(":").uppercase()
    }.getOrNull()
}

/** 廃止した接続先キャッシュのファイル名。旧バージョンが残したものを削除するためだけに持つ。 */
private const val LEGACY_CACHE_FILE_NAME = "target_cache.properties"

/** 設定のファイル名。 */
private const val SETTINGS_FILE_NAME = "settings.properties"

/**
 * 保存先。`%APPDATA%\SoundcoreSwitch\`。
 *
 * 取得できなければホーム配下に落とす（環境変数が無い環境でも起動できるようにする）。
 */
private fun defaultStorageDir(): File {
    val appData = System.getenv("APPDATA")
    return if (appData.isNullOrBlank()) {
        File(System.getProperty("user.home"), "SoundcoreSwitch")
    } else {
        File(appData, "SoundcoreSwitch")
    }
}

/**
 * 機種 ID からアダプタを引くレジストリの実装（Windows 版）。
 *
 * Android 版 `DefaultMultipointAdapterRegistry` と同じ契約。未登録の機種は null を返し、
 * 呼び出し側は null を「未対応」として扱う。
 *
 * @param adapters 機種 ID → アダプタ。
 */
private class DefaultMultipointAdapterRegistry(
    private val adapters: Map<String, MultipointAdapter>,
) : MultipointAdapterRegistry {

    override fun adapterFor(modelId: String): MultipointAdapter? = adapters[modelId]
}

/**
 * 機種アダプタから接続先一覧を取得する [TargetRepository] の実装（Windows 版）。
 *
 * Android 版 `DefaultTargetRepository` と同じ契約:
 * - キャッシュは持たない。呼ばれるたびに機種アダプタへ問い合わせる（Issue #45）。
 * - 機種アダプタが無ければ [FailureReason.UnsupportedModel] を返す。
 * - アダプタが例外を投げても落とさず [FailureReason.Unknown] に変換する。
 *
 * @param registry 機種 ID からアダプタを引くレジストリ。
 */
private class DefaultTargetRepository(
    private val registry: MultipointAdapterRegistry,
) : TargetRepository {

    override suspend fun fetch(device: EarbudsDevice): TargetListResult {
        val adapter = registry.adapterFor(device.model.id)
            ?: return TargetListResult.Unavailable(FailureReason.UnsupportedModel)

        return try {
            adapter.readTargets(device)
        } catch (e: CancellationException) {
            // コルーチンのキャンセルは失敗理由に変換せず、そのまま伝播させる。
            throw e
        } catch (e: Exception) {
            TargetListResult.Unavailable(FailureReason.Unknown)
        }
    }
}


/**
 * `java.util.Properties` にユーザー設定を保存する。
 *
 * 仕様書 F-07「前回選択機種を復元する」に対応する。
 * 保存するのは Bluetooth アドレスのみで、端末内に閉じる（仕様書 §6）。
 *
 * @param file 保存先ファイル。キャッシュとは分ける。
 */
private class PropertiesSettingsRepository(
    private val file: File,
) : SettingsRepository {

    override suspend fun lastSelectedAddress(): String? = withContext(Dispatchers.IO) {
        try {
            loadProperties(file)?.getProperty(KEY_LAST_SELECTED_ADDRESS)
                ?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 読めなければ「未設定」として扱う。復元できないだけで動作は継続できる。
            null
        }
    }

    override suspend fun setLastSelectedAddress(address: String): Unit =
        withContext(Dispatchers.IO) {
            try {
                val properties = loadProperties(file) ?: Properties()
                properties.setProperty(KEY_LAST_SELECTED_ADDRESS, address)
                storeProperties(file, properties)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 保存失敗でアプリを止めない。次回起動時に復元できないだけである。
            }
        }

    override suspend fun favoriteTargetIds(): Set<String> = withContext(Dispatchers.IO) {
        try {
            loadProperties(file)?.getProperty(KEY_FAVORITE_TARGETS)
                ?.split(SEPARATOR)
                ?.filter { it.isNotBlank() }
                ?.toSet()
                .orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptySet()
        }
    }

    override suspend fun setFavorite(targetId: String, favorite: Boolean): Unit =
        withContext(Dispatchers.IO) {
            try {
                val properties = loadProperties(file) ?: Properties()
                val current = properties.getProperty(KEY_FAVORITE_TARGETS)
                    ?.split(SEPARATOR)
                    ?.filter { it.isNotBlank() }
                    ?.toMutableSet()
                    ?: mutableSetOf()
                if (favorite) current += targetId else current -= targetId
                properties.setProperty(KEY_FAVORITE_TARGETS, current.joinToString(SEPARATOR))
                storeProperties(file, properties)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 保存失敗でアプリを止めない。
            }
        }

    override suspend fun protectionSettings(): ProtectionSettings = withContext(Dispatchers.IO) {
        try {
            val properties = loadProperties(file)
            ProtectionSettings(
                protectedTargetIds = properties?.getProperty(KEY_PROTECTED_TARGETS)
                    ?.split(SEPARATOR)
                    ?.filter { it.isNotBlank() }
                    ?.toSet()
                    .orEmpty(),
                // 旧既定値（true）は切り替えを塞ぐため、読み込み時に false へ移行する。
                // この設定を変更する UI は無いので、保存値は旧既定値と判断できる。
                neverDisconnectUnknown = properties
                    ?.getProperty(KEY_NEVER_DISCONNECT_UNKNOWN)
                    ?.toBooleanStrictOrNull()
                    ?.takeIf { properties.getProperty(KEY_PROTECTION_MIGRATED) == "true" }
                    ?: false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProtectionSettings()
        }
    }

    override suspend fun setProtectionSettings(settings: ProtectionSettings): Unit =
        withContext(Dispatchers.IO) {
            try {
                val properties = loadProperties(file) ?: Properties()
                properties.setProperty(
                    KEY_PROTECTED_TARGETS,
                    settings.protectedTargetIds.joinToString(SEPARATOR),
                )
                properties.setProperty(
                    KEY_NEVER_DISCONNECT_UNKNOWN,
                    settings.neverDisconnectUnknown.toString(),
                )
                // 明示的に保存した値は移行済みとして扱う。
                properties.setProperty(KEY_PROTECTION_MIGRATED, "true")
                storeProperties(file, properties)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 保存失敗でアプリを止めない。
            }
        }

    private companion object {
        const val KEY_LAST_SELECTED_ADDRESS = "last_selected_address"

        /** お気に入りの接続先 ID（MAC）。カンマ区切りで保存する。 */
        const val KEY_FAVORITE_TARGETS = "favorite_targets"

        /** 保護された接続先 ID（MAC）。 */
        const val KEY_PROTECTED_TARGETS = "protected_targets"

        /** 操作元を特定できない場合に自動切断を禁止するか。 */
        const val KEY_NEVER_DISCONNECT_UNKNOWN = "never_disconnect_unknown"

        /** 保護設定の移行を完了したか。旧既定値の書き換えを1回だけ行うためのフラグ。 */
        const val KEY_PROTECTION_MIGRATED = "protection_migrated_v2"

        /** 複数 ID の区切り。MAC に現れない文字を使う。 */
        const val SEPARATOR = ","
    }
}

/**
 * Properties ファイルを読む。
 *
 * 壊れたファイルや読めないファイルは例外を投げず null を返す（「無い」として扱う）。
 */
private fun loadProperties(file: File): Properties? {
    if (!file.isFile) return null
    return try {
        Properties().apply {
            FileInputStream(file).use { load(it) }
        }
    } catch (e: Exception) {
        null
    }
}

/**
 * Properties ファイルを書く。
 *
 * 親ディレクトリが無ければ作る。一時ファイルに書いてから置き換え、
 * 書き込み途中で落ちても既存の内容を壊さないようにする。
 */
private fun storeProperties(file: File, properties: Properties) {
    val parent = file.parentFile
    if (parent != null && !parent.isDirectory) parent.mkdirs()

    val temporary = File(parent, "${file.name}.tmp")
    FileOutputStream(temporary).use { properties.store(it, null) }

    // Windows の renameTo は既存ファイルがあると失敗するため、先に消してから置き換える。
    if (file.exists() && !file.delete()) {
        temporary.delete()
        FileOutputStream(file).use { properties.store(it, null) }
        return
    }
    if (!temporary.renameTo(file)) {
        // 置き換えに失敗したら直接書く。内容は失われない。
        FileOutputStream(file).use { properties.store(it, null) }
        temporary.delete()
    }
}

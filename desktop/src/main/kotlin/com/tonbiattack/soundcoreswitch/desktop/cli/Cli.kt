package com.tonbiattack.soundcoreswitch.desktop.cli

import com.tonbiattack.soundcoreswitch.desktop.platform.DesktopContainer
import com.tonbiattack.soundcoreswitch.domain.adapter.ScanResult
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.presentation.toMessage
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import kotlin.system.exitProcess

/**
 * Windows 版のコマンドライン。
 *
 * 画面と同じユースケース（[com.tonbiattack.soundcoreswitch.domain.usecase.SwitchTargetUseCase]）を
 * 使う。AI・スクリプト・ショートカットから呼べるように、JSON 出力と終了コードを用意する。
 *
 * 使用例:
 * ```
 * soundcore-switch-cli list --json
 * soundcore-switch-cli switch --target 2
 * soundcore-switch-cli switch --target "Pixel" --earbuds "Space A40"
 * ```
 *
 * 常駐アプリ（画面・トレイ）と同じイヤホンを共有する。同時操作はロックで弾き、
 * 終了コード 75（実行中）で返す。
 */
fun main(args: Array<String>) {
    // パイプ・リダイレクト（`System.console() == null`）のときは UTF-8 で書く。
    // 対話コンソールでは Windows のコードページに任せる（化けない）。
    if (System.console() == null) {
        System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, "UTF-8"))
        System.setErr(PrintStream(FileOutputStream(FileDescriptor.err), true, "UTF-8"))
    }
    exitProcess(Cli().run(args.toList()))
}

/** 終了コード。 */
object ExitCode {
    const val OK = 0
    const val UNEXPECTED = 1
    const val FAILED = 2
    const val USAGE = 3
    const val TIMEOUT = 4
    const val NOT_FOUND = 5
    /** 他の操作（画面・別の CLI）が実行中。 */
    const val BUSY = 75
}

/** 解析済みのコマンド。 */
sealed interface CliCommand {
    data class List(val json: Boolean) : CliCommand
    data class Status(val json: Boolean) : CliCommand
    data class Switch(
        val targetSelector: String,
        val earbudsSelector: String?,
        val json: Boolean,
        val dryRun: Boolean,
        val timeoutMillis: Long,
    ) : CliCommand
    data object Help : CliCommand
}

/** 引数の解析結果。エラー時は [error] に理由が入る。 */
data class CliParseResult(val command: CliCommand?, val error: String?)

/** 引数を解析する。 */
fun parseArguments(args: List<String>): CliParseResult {
    val json = args.contains("--json")
    val filtered = args.filterNot { it == "--json" }
    val command = filtered.firstOrNull()
        ?: return CliParseResult(null, null)

    fun valueOf(name: String): String? {
        val index = filtered.indexOf(name)
        if (index >= 0 && index + 1 < filtered.size) return filtered[index + 1]
        return filtered.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")
    }

    return when (command) {
        "list" -> CliParseResult(CliCommand.List(json), null)
        "status" -> CliParseResult(CliCommand.Status(json), null)
        "help", "--help", "-h" -> CliParseResult(CliCommand.Help, null)
        "switch" -> {
            val target = valueOf("--target")
                ?: filtered.firstOrNull { !it.startsWith("--") && it != "switch" && it != valueOf("--earbuds") }
            if (target.isNullOrBlank()) {
                CliParseResult(null, "--target（番号・MAC・名前）を指定してください。")
            } else {
                val timeoutSeconds = valueOf("--timeout")?.toLongOrNull() ?: DEFAULT_TIMEOUT_SECONDS
                if (timeoutSeconds <= 0) {
                    CliParseResult(null, "--timeout は 1 秒以上で指定してください。")
                } else {
                    CliParseResult(
                        CliCommand.Switch(
                            targetSelector = target,
                            earbudsSelector = valueOf("--earbuds"),
                            json = json,
                            dryRun = filtered.contains("--dry-run"),
                            timeoutMillis = timeoutSeconds * 1000,
                        ),
                        null,
                    )
                }
            }
        }
        else -> CliParseResult(null, "不明なコマンドです: $command")
    }
}

/** CLI 本体。標準出力・標準エラーを差し替えられるようにしてテスト可能にする。 */
class Cli(
    private val stdout: PrintStream = System.out,
    private val stderr: PrintStream = System.err,
    private val containerFactory: () -> DesktopContainer = { DesktopContainer() },
) {
    fun run(args: List<String>): Int {
        val parsed = parseArguments(args)
        if (parsed.error != null) {
            stderr.println(parsed.error)
            stderr.println(USAGE_TEXT)
            return ExitCode.USAGE
        }
        val command = parsed.command ?: run {
            stdout.println(USAGE_TEXT)
            return ExitCode.OK
        }
        if (command is CliCommand.Help) {
            stdout.println(USAGE_TEXT)
            return ExitCode.OK
        }

        return try {
            runBlocking {
                when (command) {
                    is CliCommand.List -> list(command)
                    is CliCommand.Status -> status(command)
                    is CliCommand.Switch -> switch(command)
                    CliCommand.Help -> ExitCode.OK
                }
            }
        } catch (e: TimeoutCancellationException) {
            stderr.println("時間内に完了しませんでした。")
            ExitCode.TIMEOUT
        } catch (e: Exception) {
            // 例外文言には端末識別子が混ざり得るため、そのまま出さない。
            stderr.println("処理できませんでした。イヤホンの接続状態を確認してください。")
            ExitCode.UNEXPECTED
        }
    }

    private suspend fun list(command: CliCommand.List): Int {
        val container = containerFactory()
        val devices = when (val scan = container.scanner.scan()) {
            is ScanResult.Found -> scan.devices
            is ScanResult.Unavailable -> {
                reportFailure(command.json, "list", scan.reason, devices = emptyList())
                return exitCodeFor(scan.reason)
            }
        }
        if (devices.isEmpty()) {
            stderr.println("Soundcore のイヤホンが見つかりません。ペアリングと接続を確認してください。")
            if (command.json) stdout.println("""{"command":"list","ok":false,"error":"not_found"}""")
            return ExitCode.NOT_FOUND
        }

        val rows = devices.map { device -> device to fetchTargets(container, device) }

        if (command.json) {
            stdout.println(buildJsonForList(rows))
        } else {
            rows.forEachIndexed { index, (device, result) ->
                stdout.println("${index + 1}. ${earbudsLabel(device)} ${statusText(device.connection)}")
                when (result) {
                    is TargetListResult.Available -> result.targets.forEachIndexed { targetIndex, target ->
                        stdout.println("   ${targetIndex + 1}. ${targetLine(target)}")
                    }
                    is TargetListResult.Unavailable ->
                        stdout.println("   接続先: 取得できません（${result.reason.toMessage().title}）")
                }
            }
        }
        return ExitCode.OK
    }

    private suspend fun status(command: CliCommand.Status): Int {
        val container = containerFactory()
        val resolution = resolveEarbuds(container, null) ?: return notFound(command.json, "status")
        val result = fetchTargets(container, resolution.device)
        if (command.json) {
            stdout.println(buildJsonForStatus(resolution.device, result))
        } else {
            stdout.println(earbudsLabel(resolution.device))
            when (result) {
                is TargetListResult.Available -> result.targets.forEachIndexed { index, target ->
                    stdout.println("  ${index + 1}. ${targetLine(target)}")
                }
                is TargetListResult.Unavailable ->
                    stdout.println("  接続先を取得できません（${result.reason.toMessage().title}）")
            }
        }
        return if (result is TargetListResult.Unavailable) exitCodeFor(result.reason) else ExitCode.OK
    }

    private suspend fun switch(command: CliCommand.Switch): Int {
        val container = containerFactory()
        val resolution = resolveEarbuds(container, command.earbudsSelector)
            ?: return notFound(command.json, "switch")

        val targets = when (val fetched = fetchTargets(container, resolution.device)) {
            is TargetListResult.Available -> fetched.targets
            is TargetListResult.Unavailable -> {
                reportFailure(command.json, "switch", fetched.reason, devices = emptyList())
                return exitCodeFor(fetched.reason)
            }
        }

        val target = selectTarget(targets, parseSelector(command.targetSelector))
        if (target == null) {
            stderr.println("接続先が見つかりません: ${command.targetSelector}")
            targets.forEachIndexed { index, item ->
                stderr.println("  ${index + 1}. ${item.displayName} ${statusText(item.status)}")
            }
            if (command.json) {
                stdout.println(
                    """{"command":"switch","ok":false,"error":"target_not_found","targets":${jsonTargets(targets)}}""",
                )
            }
            return ExitCode.NOT_FOUND
        }

        if (command.dryRun) {
            if (command.json) {
                stdout.println(
                    """{"command":"switch","ok":true,"dryRun":true,"target":${jsonTarget(target)},"earbuds":${jsonEarbuds(resolution.device)}}""",
                )
            } else {
                stdout.println(
                    "（dry-run）${resolution.device.displayName} を ${target.displayName} へ切り替えます。",
                )
            }
            return ExitCode.OK
        }

        val startedAt = System.nanoTime()
        val result = withTimeout(command.timeoutMillis) {
            container.switchTarget.execute(resolution.device, target)
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

        return when (result) {
            is SwitchResult.Confirmed -> {
                if (command.json) {
                    stdout.println(
                        """{"command":"switch","ok":true,"elapsedMs":$elapsedMs,"earbuds":${jsonEarbuds(resolution.device)},"target":${jsonTarget(result.target)}}""",
                    )
                } else {
                    stdout.println(
                        "切り替えました: ${result.target.displayName}（${elapsedMs}ms）",
                    )
                }
                ExitCode.OK
            }
            is SwitchResult.Failed -> {
                val message = result.reason.toMessage()
                stderr.println("切り替えできません: ${message.title}")
                stderr.println(message.detail)
                if (command.json) {
                    stdout.println(
                        """{"command":"switch","ok":false,"error":${jsonString(errorName(result.reason))},"title":${jsonString(message.title)},"detail":${jsonString(message.detail)},"elapsedMs":$elapsedMs}""",
                    )
                }
                exitCodeFor(result.reason)
            }
        }
    }

    private class EarbudsResolution(val device: EarbudsDevice)

    private suspend fun resolveEarbuds(
        container: DesktopContainer,
        selector: String?,
    ): EarbudsResolution? {
        val devices = when (val scan = container.scanner.scan()) {
            is ScanResult.Found -> scan.devices
            is ScanResult.Unavailable -> emptyList()
        }
        if (devices.isEmpty()) return null
        val lastSelected = runCatching { container.settings.lastSelectedAddress() }.getOrNull()
        val selected = selectEarbuds(devices, selector?.let(::parseSelector), lastSelected)
            ?: return null
        return EarbudsResolution(selected)
    }

    private suspend fun fetchTargets(
        container: DesktopContainer,
        device: EarbudsDevice,
    ): TargetListResult = container.targetRepository.fetch(device)

    private fun notFound(json: Boolean, command: String): Int {
        stderr.println("対象のイヤホンが見つかりません。ペアリングと接続を確認してください。")
        if (json) stdout.println("""{"command":"$command","ok":false,"error":"not_found"}""")
        return ExitCode.NOT_FOUND
    }

    private fun reportFailure(json: Boolean, command: String, reason: FailureReason, devices: List<EarbudsDevice>) {
        val message = reason.toMessage()
        stderr.println("${message.title}: ${message.detail}")
        if (json) {
            stdout.println(
                """{"command":"$command","ok":false,"error":${jsonString(errorName(reason))},"title":${jsonString(message.title)},"detail":${jsonString(message.detail)}}""",
            )
        }
    }

    private fun targetLine(target: MultipointTarget): String {
        val self = if (target.isThisDevice) " このPC" else ""
        return "${target.displayName}  ${statusText(target.status)}$self  ${target.id}"
    }

    /** 画面と同じ表記。名前に機種名が含まれていれば重ねて出さない。 */
    private fun earbudsLabel(device: EarbudsDevice): String {
        val model = device.model.displayName
        return if (device.displayName.contains(model, ignoreCase = true)) {
            device.displayName
        } else {
            "${device.displayName} ($model)"
        }
    }

    private fun statusText(status: ConnectionStatus): String = when (status) {
        ConnectionStatus.CONNECTED -> "接続中"
        ConnectionStatus.DISCONNECTED -> "切断中"
        ConnectionStatus.UNKNOWN -> "状態不明"
    }

    /** 終了コードへ変換する。 */
    private fun exitCodeFor(reason: FailureReason): Int = when (reason) {
        FailureReason.Busy -> ExitCode.BUSY
        FailureReason.Timeout -> ExitCode.TIMEOUT
        else -> ExitCode.FAILED
    }

    private fun errorName(reason: FailureReason): String = failureReasonName(reason)
}

/** [FailureReason] を JSON・ログ向けの短い名前へ変換する。 */
internal fun failureReasonName(reason: FailureReason): String = when (reason) {
    FailureReason.BluetoothOff -> "bluetooth_off"
    FailureReason.PermissionDenied -> "permission_denied"
    FailureReason.EarbudsNotConnected -> "earbuds_not_connected"
    FailureReason.UnsupportedModel -> "unsupported_model"
    FailureReason.Timeout -> "timeout"
    FailureReason.TargetListUnavailable -> "target_list_unavailable"
    FailureReason.TargetListIncomplete -> "target_list_incomplete"
    FailureReason.SwitchUnconfirmed -> "switch_unconfirmed"
    FailureReason.SwitchNotRetained -> "switch_not_retained"
    FailureReason.DisconnectUnconfirmed -> "disconnect_unconfirmed"
    FailureReason.TargetNotFound -> "target_not_found"
    FailureReason.Busy -> "busy"
    is FailureReason.CannotFreeConnectionSlot -> "cannot_free_slot"
    FailureReason.Unknown -> "unknown"
}

/** JSON 文字列を組み立てる（外部ライブラリを増やさない）。 */
internal fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { char ->
        when (char) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
        }
    }
    append('"')
}

internal fun jsonEarbuds(device: EarbudsDevice): String =
    """{"name":${jsonString(device.displayName)},"model":${jsonString(device.model.displayName)},"support":${jsonString(device.supportLevel.name.lowercase())},"connection":${jsonString(device.connection.name.lowercase())}}"""

internal fun jsonTarget(target: MultipointTarget): String =
    """{"id":${jsonString(target.id)},"name":${jsonString(target.displayName)},"status":${jsonString(target.status.name.lowercase())},"thisDevice":${target.isThisDevice}}"""

internal fun jsonTargets(targets: List<MultipointTarget>): String =
    targets.joinToString(prefix = "[", postfix = "]") { jsonTarget(it) }

private fun buildJsonForList(rows: List<Pair<EarbudsDevice, TargetListResult>>): String =
    rows.mapIndexed { index, (device, result) ->
        val targets = when (result) {
            is TargetListResult.Available -> jsonTargets(result.targets)
            is TargetListResult.Unavailable -> "[]"
        }
        val error = when (result) {
            is TargetListResult.Available -> ""
            is TargetListResult.Unavailable -> ""","targetsError":${jsonString(failureReasonName(result.reason))}"""
        }
        """{"index":${index + 1},"earbuds":${jsonEarbuds(device)},"targets":$targets$error}"""
    }.joinToString(prefix = """{"command":"list","ok":true,"items":[""", postfix = "]}")

private fun buildJsonForStatus(device: EarbudsDevice, result: TargetListResult): String {
    val targets = when (result) {
        is TargetListResult.Available -> jsonTargets(result.targets)
        is TargetListResult.Unavailable -> "[]"
    }
    val error = when (result) {
        is TargetListResult.Available -> ""
        is TargetListResult.Unavailable -> ""","targetsError":${jsonString(failureReasonName(result.reason))}"""
    }
    return """{"command":"status","ok":true,"earbuds":${jsonEarbuds(device)},"targets":$targets$error}"""
}

private const val DEFAULT_TIMEOUT_SECONDS = 60L

private val USAGE_TEXT = """
    使い方:
      soundcore-switch-cli list    [--json]
      soundcore-switch-cli status  [--json]
      soundcore-switch-cli switch  --target <番号|MAC|名前> [--earbuds <番号|MAC|名前>]
                                   [--dry-run] [--timeout 秒] [--json]

    接続先の指定:
      番号     list が出す 1 始まりの番号
      MAC      OS の表記でも一覧の表記でもよい（バイト順の違いは吸収する）
      名前     大文字小文字を区別しない部分一致

    終了コード:
      0 成功 / 1 想定外 / 2 切り替え失敗 / 3 引数エラー
      4 タイムアウト / 5 見つからない / 75 別の操作が実行中
""".trimIndent()

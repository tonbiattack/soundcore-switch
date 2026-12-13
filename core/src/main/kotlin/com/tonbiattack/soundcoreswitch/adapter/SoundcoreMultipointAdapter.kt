package com.tonbiattack.soundcoreswitch.adapter

import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapter
import com.tonbiattack.soundcoreswitch.domain.model.ConnectionStatus
import com.tonbiattack.soundcoreswitch.domain.model.DisconnectBlockReason
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MacAddress
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.ProtectionSettings
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetKind
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import com.tonbiattack.soundcoreswitch.domain.usecase.SelectDisconnectCandidateUseCase
import com.tonbiattack.soundcoreswitch.protocol.CommandChannel
import com.tonbiattack.soundcoreswitch.protocol.DeviceListAssembler
import com.tonbiattack.soundcoreswitch.protocol.DeviceListSnapshot
import com.tonbiattack.soundcoreswitch.protocol.LogRedaction
import com.tonbiattack.soundcoreswitch.protocol.RawDevice
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreProtocol
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreTransport
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreTransportException
import com.tonbiattack.soundcoreswitch.protocol.SoundcoreUuids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Soundcore のマルチポイント制御アダプタ。
 *
 * 実機で解読したプロトコル（`docs/RESEARCH.md`）を使って、接続先一覧の取得と
 * 切り替えを行う。Android と Windows で共通に使える。
 *
 * 切り替えの手順（実機で確認した制約に基づく）:
 * 1. 現在の接続先一覧を取得する。
 * 2. 対象が既に接続中なら、何もせず成功として扱う。
 * 3. 接続上限（通常2台）に達している場合、**先に1台を切断する**。
 *    これを省くと接続コマンドが効かない（実機で確認済み）。
 * 4. 対象へ接続コマンドを送る。
 * 5. 一覧を再取得し、対象が接続中になったことを確認する。
 *
 * @param transport プラットフォームごとの RFCOMM 実装。
 * @param maxConnections 同時接続の上限。実測では 2。
 * @param timeoutMillis 応答を待つ時間。
 */
class SoundcoreMultipointAdapter(
    private val transport: SoundcoreTransport,
    /** このアダプタが担当する機種 ID。既定は Liberty 4 NC。 */
    override val modelId: String = MODEL_ID,
    private val maxConnections: Int = 2,
    private val timeoutMillis: Long = 4_000,
    /**
     * 切断コマンドを送ってから接続コマンドを送るまでの待ち時間。
     *
     * イヤホンは切断処理が終わるまで接続枠を空けない。待たずに接続を送ると無視される。
     * 実機（Liberty 4 NC）で調整した値。
     */
    private val disconnectSettleMillis: Long = 1_500,
    /**
     * 切断が反映されないときに再確認する間隔。
     *
     * イヤホンが切断処理を終えて一覧に反映するまで時間がかかる。
     * 1回の確認で諦めると、実際には切れているのに「切断できなかった」と
     * 誤判定して切り替えが不安定になる。
     */
    private val disconnectRetryIntervalMillis: Long = 400,
    /**
     * 接続コマンド送信後、最初に状態を確認するまでの待ち時間。
     *
     * 実機では接続の反映に数百ミリ秒かかる程度で、1.5 秒待つと体感が遅くなる。
     * 短く待って何度も状態を取り直す方が、成功時は速く、失敗時も同じ時間で判定できる
     * （Issue #53）。
     */
    private val confirmInitialDelayMillis: Long = 200,
    /** 確認が取れないときに再試行する間隔。 */
    private val confirmRetryIntervalMillis: Long = 250,
    /**
     * 切り替え成立後、次のコマンドを受け付けるまで待つ時間。
     *
     * イヤホンは切り替え処理を終えるまで次のコマンドを受け付けない。
     * 待たずに連続で切り替えると「応答がありませんでした」になる（実機で確認）。
     * 体感を損なわない範囲で、確実に処理が終わる長さにする。
     */
    private val switchSettleMillis: Long = 1_000,
    /**
     * 接続が維持されているかを確認するまでの待ち時間。
     *
     * 「接続中」と報告された直後に切れる現象があるため、すぐには判定しない。
     * 実機では接続音の直後に切断されることがあり、1〜2秒では足りない場合がある。
     * 待ちすぎると操作が遅くなるため、体感と確実さのバランスで決める。
     */
    private val retentionSettleMillis: Long = 2_000,
    /**
     * 操作元（この端末）の接続先 ID（MAC）を返す。
     *
     * 接続上限に達したとき、この端末自身を切断しないために使う。
     * **名前ではなく ID で判定する**（端末名は変更でき、同名もあり得るため）。
     * 特定できなければ null。その場合の挙動は [ProtectionSettings] に従う。
     */
    private val thisDeviceIdProvider: () -> String? = { null },
    /**
     * 操作元（この端末）の Bluetooth 名を返す。
     *
     * [thisDeviceIdProvider] が null を返したときの代替。
     * Android 10 以降はローカル MAC を取得できないため、名前で照合するしかない。
     * 名前も取れなければ null。
     */
    private val thisDeviceNameProvider: () -> String? = { null },
    /** 保護設定の供給元。切断してよい端末を制限する。 */
    private val protectionProvider: () -> ProtectionSettings = { ProtectionSettings() },
    /** 診断用のログ出力。既定は何もしない（`:core` は Android に依存しないため）。 */
    private val logger: (String) -> Unit = {},
) : MultipointAdapter {

    private val selectCandidate = SelectDisconnectCandidateUseCase()

    /**
     * 操作元（この端末）の ID と名前。
     *
     * MAC が取れない環境（Windows など）では名前で代用する。
     */
    private fun thisDeviceIdentity(): Pair<String?, String?> {
        val id = runCatching { thisDeviceIdProvider() }.getOrNull()
        val name = if (id == null) {
            runCatching { thisDeviceNameProvider() }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return id to name
    }

    override suspend fun readTargets(device: EarbudsDevice): TargetListResult {
        val modelCode = SoundcoreUuids.modelCodeOf(device.model.id)
            ?: return TargetListResult.Unavailable(FailureReason.UnsupportedModel)
        val (thisId, thisName) = thisDeviceIdentity()

        return try {
            withChannel(device.address, modelCode) { channel ->
                val startedAt = System.nanoTime()
                val snapshot = fetchDevices(channel)
                logger("一覧取得 所要=${elapsedMillis(startedAt)}ms")
                when {
                    snapshot == null ->
                        TargetListResult.Unavailable(FailureReason.TargetListUnavailable)
                    // 部分取得は「取得不可」として扱う。不完全な一覧を
                    // 「接続先がこれだけ」と表示すると、存在する端末を隠してしまう。
                    !snapshot.isComplete ->
                        TargetListResult.Unavailable(FailureReason.TargetListIncomplete)
                    else -> TargetListResult.Available(
                        snapshot.devices.map { it.toTarget(thisId, thisName) },
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SoundcoreTransportException) {
            TargetListResult.Unavailable(FailureReason.TargetListUnavailable)
        } catch (e: Exception) {
            TargetListResult.Unavailable(FailureReason.Unknown)
        }
    }

    override suspend fun switchTo(
        device: EarbudsDevice,
        target: MultipointTarget,
        disconnectCandidateId: String?,
    ): SwitchResult {
        val modelCode = SoundcoreUuids.modelCodeOf(device.model.id)
            ?: return SwitchResult.Failed(FailureReason.UnsupportedModel)

        // 操作元（この端末）の接続先 ID。切断対象から除外するために使う。
        // 名前ではなく ID（MAC）で判定する。端末名は変更でき、同名もあり得るため。
        // MAC が取れない場合（Android 10 以降 / Windows の一部）は名前で照合する。
        val (thisDeviceId, thisDeviceName) = thisDeviceIdentity()
        val protection = runCatching { protectionProvider() }.getOrDefault(ProtectionSettings())

        // 値そのものは残さない（MAC・端末名はログに出さない方針）。
        logger(
            "操作元の判定: " + when {
                thisDeviceId != null -> "MAC で特定"
                thisDeviceName != null -> "名前で特定"
                else -> "特定できず（切断は行わない）"
            },
        )

        return try {
            withChannel(device.address, modelCode) { channel ->
            // 切り替えの判断には完全な一覧だけを使う。
            // 部分取得で判断すると、存在する端末を「無い」と誤認して
            // 誤った切断対象を選ぶ恐れがある。
            val switchStartedAt = System.nanoTime()
            val listStartedAt = System.nanoTime()
            val before = fetchCompleteDevices(channel)
                ?: return@withChannel SwitchResult.Failed(FailureReason.TargetListIncomplete)
            val listMillis = elapsedMillis(listStartedAt)
            var disconnectMillis = 0L
            var connectMillis = 0L
            var confirmMillis = 0L
            var retentionMillis = 0L
            var settleMillis = 0L

            val wanted = before.firstOrNull { it.mac.equals(target.id, ignoreCase = true) }
                ?: return@withChannel SwitchResult.Failed(FailureReason.TargetNotFound)

            // 既に対象が接続中なら、切断して繋ぎ直す必要はない。
            //
            // **ただし「接続中」と報告された直後に切れる場合がある**（実機で確認）。
            // 一覧の1回の読み取りだけで成功を返すと、直後に切断されても
            // 「切り替えました」と表示してしまい、利用者は理由が分からない。
            // 少し待って維持されているかを確かめてから成功とする。
            if (wanted.connected) {
                val kept = retentionAt(channel, wanted.mac)
                logger("既に接続中: 維持=${kept}")
                // 維持が確認できた、または読み取り失敗で判断できない場合は
                // 現状を尊重して成功とする（読み取り失敗で操作を妨げない）。
                if (kept != false) {
                    return@withChannel SwitchResult.Confirmed(
                        wanted.toTarget(thisDeviceId, thisDeviceName),
                    )
                }
            }

            // ここから先は接続コマンドが必要。対象が「接続中と報告されたが
            // 実際には切れていた」可能性があるため、一覧を取り直して判断する。
            val list = if (wanted.connected) {
                fetchCompleteDevices(channel)
                    ?: return@withChannel SwitchResult.Failed(FailureReason.TargetListIncomplete)
            } else {
                before
            }
            val current = list.firstOrNull { it.mac.equals(target.id, ignoreCase = true) }
                ?: return@withChannel SwitchResult.Failed(FailureReason.TargetNotFound)
            if (current.connected) {
                // 取り直したら接続中に戻っていた。改めて接続する必要はない。
                return@withChannel SwitchResult.Confirmed(
                    current.toTarget(thisDeviceId, thisDeviceName),
                )
            }

            // 接続上限に達しているなら、先に1台を切断する。
            // これをしないと接続コマンドが無視される（実機で確認済み）。
            val connected = list.filter { it.connected }
                .map { it.toTarget(thisDeviceId, thisDeviceName) }
            if (connected.size >= maxConnections) {
                val disconnectStartedAt = System.nanoTime()
                val selection = selectCandidate.select(
                    connected,
                    protection,
                    thisDeviceId,
                    thisDeviceName,
                )
                logger(
                    "切断候補=${selection.candidates.map { LogRedaction.deviceId(it.id) }} " +
                        "操作元=${LogRedaction.deviceId(thisDeviceId)} " +
                        "操作元名=${LogRedaction.deviceName(thisDeviceName)} " +
                        "保護=${protection.protectedTargetIds.size}件",
                )

                if (!selection.hasCandidates) {
                    // 安全に切断できる端末が無い。誤切断を避けて中止する。
                    val reason = selection.blockReason ?: DisconnectBlockReason.NoConnectedTargets
                    logger("切断候補を選べないため中止する: $reason")
                    return@withChannel SwitchResult.Failed(FailureReason.CannotFreeConnectionSlot(reason))
                }

                // 切断は対象によって拒否されることがある（実機で確認）。
                // 拒否された場合は次の候補を試す。1台も切れなければ失敗として返す。
                //
                // 優先順位の下位を狙って呼び出し側が候補を指定してきた場合は、
                // その端末を先に試す（保護・自分自身は候補に含まれない）。
                val candidates = if (disconnectCandidateId == null) {
                    selection.candidates
                } else {
                    selection.candidates.sortedBy {
                        if (MacAddress.sameDevice(it.id, disconnectCandidateId)) 0 else 1
                    }
                }
                var freed = false
                for (victim in candidates) {
                    sendCommand(
                        channel = channel,
                        command = SoundcoreProtocol.Cmd.DISCONNECT_DEVICE,
                        body = SoundcoreProtocol.parseMac(victim.id),
                    )

                    // 実際に切断されたかを一覧の再取得で確認する。
                    // 応答の有無では判定できない（応答なしで成功する場合がある）。
                    //
                    // **1回の確認では足りない。** イヤホンが切断処理を終えて一覧に
                    // 反映するまで時間がかかるため、1回だけ見て「切断できなかった」と
                    // 判定すると、実際には切れているのに次の候補へ進んでしまう
                    // （実機で切り替えが不安定になる原因）。
                    val outcome = awaitDisconnected(channel, victim.id)
                    when (outcome) {
                        DisconnectOutcome.DISCONNECTED -> {
                            freed = true
                            break
                        }
                        // 切断後に一覧が取れない＝通信が途切れた。
                        // 操作元（この端末）を切ってしまった可能性が高い。
                        // これ以上進むと何もできなくなるため中止する。
                        DisconnectOutcome.LOST_CONNECTION -> {
                            logger("切断後に通信が途切れた。操作元を切った可能性があるため中止する")
                            return@withChannel SwitchResult.Failed(
                                FailureReason.CannotFreeConnectionSlot(
                                    DisconnectBlockReason.CutThisDevice,
                                ),
                            )
                        }
                        DisconnectOutcome.STILL_CONNECTED -> Unit
                    }
                }

                if (!freed) {
                    // 1台も切断できなかった。上限が空かないため接続しても無駄になる。
                    logger("切断できた端末が無いため中止する")
                    return@withChannel SwitchResult.Failed(FailureReason.SwitchUnconfirmed)
                }
                disconnectMillis = elapsedMillis(disconnectStartedAt)
            }

            val connectStartedAt = System.nanoTime()
            sendCommand(
                channel = channel,
                command = SoundcoreProtocol.Cmd.CONNECT_DEVICE,
                body = SoundcoreProtocol.parseMac(wanted.mac),
            )
            connectMillis = elapsedMillis(connectStartedAt)
            logger("接続コマンド送信 target=${LogRedaction.deviceId(wanted.mac)}")

            // 状態を再取得して、実際に接続中になったことを確認する。
            // イヤホンが接続を確立するまで時間がかかるため、反映されるまで繰り返し確認する。
            // 1回だけだと、まだ反映されていない瞬間を見て「失敗」と誤判定する。
            //
            // 固定の長い待機ではなく、短い間隔で状態を取り直す（Issue #53）。
            // 接続は多くの場合1回目の確認で成立しており、長い初期待機は待つだけになる。
            var confirmed: RawDevice? = null
            var lastList: List<RawDevice>? = null
            val confirmStartedAt = System.nanoTime()
            for (attempt in 0 until CONFIRM_ATTEMPTS) {
                delay(
                    if (attempt == 0) confirmInitialDelayMillis else confirmRetryIntervalMillis,
                )
                val current = fetchCompleteDevices(channel) ?: continue
                lastList = current
                confirmed = current.firstOrNull { it.mac.equals(wanted.mac, ignoreCase = true) }
                logger("確認${attempt + 1}回目 ${LogRedaction.deviceList(current)}")
                if (confirmed?.connected == true) break
            }

            confirmMillis = elapsedMillis(confirmStartedAt)
            if (lastList == null) return@withChannel SwitchResult.Failed(FailureReason.SwitchUnconfirmed)
            val finalTarget = confirmed
                ?: return@withChannel SwitchResult.Failed(FailureReason.TargetNotFound)

            if (finalTarget.connected) {
                // 切り替えが成立した。イヤホンが次のコマンドを受け付けられるように
                // なるまで待つ。待たずに連続で切り替えると、前の処理が終わっておらず
                // 「応答がありませんでした」になる（実機で確認）。
                val settleStartedAt = System.nanoTime()
                delay(switchSettleMillis)
                settleMillis = elapsedMillis(settleStartedAt)

                // 落ち着いた後も接続が維持されているかを確認する。
                //
                // 実機で「接続直後は接続中になるが、少し経つと切断中に戻る」
                // 現象が報告されている。接続コマンドの直後だけを見て成功と
                // 判定すると、この「すぐ切れる」状態を成功として表示してしまう。
                val retentionStartedAt = System.nanoTime()
                val kept = retentionAt(channel, wanted.mac)
                retentionMillis = elapsedMillis(retentionStartedAt)
                logger("落ち着き後の確認: 維持=$kept")

                if (kept == false) {
                    // 接続は一瞬成立したが維持されなかった。
                    // 成功として返すと「切り替えたのに戻る」と利用者を混乱させる。
                    return@withChannel SwitchResult.Failed(FailureReason.SwitchNotRetained)
                }
                // 時間の内訳を残す。どこで待たされているかを後から判断できるようにする。
                // 合計は画面・CLI にも出す（docs/RESEARCH.md §9.3）。
                logger(
                    "切り替え所要 合計=${elapsedMillis(switchStartedAt)}ms " +
                        "一覧=${listMillis} 切断=${disconnectMillis} 接続=${connectMillis} " +
                        "確認=${confirmMillis} 待機=${settleMillis} 維持=${retentionMillis}",
                )
                SwitchResult.Confirmed(
                finalTarget.toTarget(thisDeviceId, thisDeviceName),
                elapsedMillis(switchStartedAt),
            )
            } else {
                SwitchResult.Failed(FailureReason.SwitchUnconfirmed)
            }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SoundcoreTransportException) {
            logger("通信失敗: ${LogRedaction.error(e)}")
            SwitchResult.Failed(FailureReason.Timeout)
        } catch (e: Exception) {
            logger("想定外の失敗: ${LogRedaction.error(e)}")
            SwitchResult.Failed(FailureReason.Unknown)
        }
    }

    override suspend fun disconnect(device: EarbudsDevice, targetId: String): SwitchResult {
        val modelCode = SoundcoreUuids.modelCodeOf(device.model.id)
            ?: return SwitchResult.Failed(FailureReason.UnsupportedModel)
        val (thisDeviceId, thisDeviceName) = thisDeviceIdentity()
        val startedAt = System.nanoTime()

        return try {
            withChannel(device.address, modelCode) { channel ->
                sendCommand(
                    channel = channel,
                    command = SoundcoreProtocol.Cmd.DISCONNECT_DEVICE,
                    body = SoundcoreProtocol.parseMac(targetId),
                )
                // 応答の有無では判定できない。一覧を取り直して切断を確認する。
                when (awaitDisconnected(channel, targetId)) {
                    DisconnectOutcome.DISCONNECTED -> {
                        logger("切断を確認した")
                        SwitchResult.Confirmed(
                            target = MultipointTarget(
                                id = targetId,
                                displayName = targetId,
                                kind = TargetKind.UNKNOWN,
                                status = ConnectionStatus.DISCONNECTED,
                                isThisDevice = isThisDevice(targetId, thisDeviceId, thisDeviceName),
                            ),
                            elapsedMillis = elapsedMillis(startedAt),
                        )
                    }
                    // 自分の接続を切った場合、以後の一覧取得は失敗する。
                    // 利用者が明示的に選んだ操作なので、成功として扱う。
                    DisconnectOutcome.LOST_CONNECTION -> {
                        logger("切断後に通信が途切れた（この端末の可能性）")
                        SwitchResult.Confirmed(
                            target = MultipointTarget(
                                id = targetId,
                                displayName = targetId,
                                kind = TargetKind.UNKNOWN,
                                status = ConnectionStatus.DISCONNECTED,
                                isThisDevice = true,
                            ),
                            elapsedMillis = elapsedMillis(startedAt),
                        )
                    }
                    DisconnectOutcome.STILL_CONNECTED ->
                        SwitchResult.Failed(FailureReason.DisconnectUnconfirmed)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SoundcoreTransportException) {
            logger("通信失敗: ${LogRedaction.error(e)}")
            SwitchResult.Failed(FailureReason.Timeout)
        } catch (e: Exception) {
            logger("想定外の失敗: ${LogRedaction.error(e)}")
            SwitchResult.Failed(FailureReason.Unknown)
        }
    }

    /** 指定した接続先がこの端末自身かを判定する。 */
    private fun isThisDevice(
        targetId: String,
        thisDeviceId: String?,
        thisDeviceName: String?,
    ): Boolean = when {
        thisDeviceId != null -> MacAddress.sameDevice(targetId, thisDeviceId)
        thisDeviceName != null -> targetId.equals(thisDeviceName, ignoreCase = true)
        else -> false
    }

    /**
     * 接続先一覧を取得する。分割パケットをすべて集める。
     *
     * @return 取得できなければ null。
     */
    /**
     * 接続先一覧を取得する。分割パケットをすべて集めて組み立てる。
     *
     * **完全に取得できたかを区別する。** 部分取得を「一覧のすべて」として扱うと、
     * 実際には接続中の端末を「切断中」と誤認して自動切断の対象にしたり、
     * 接続成功の判定を誤ったりする。
     *
     * @return 取得できなければ null。部分取得の場合は [DeviceListSnapshot.isComplete] が false。
     */
    /**
     * 1回の操作の中で接続を使い回す。
     *
     * 接続の確立には毎回時間がかかるため、対応している実装では1回の切り替えの間
     * ソケットを共有する（`docs/RESEARCH.md` §9）。
     * 開けない実装（Android・テスト用の偽物）では、従来どおり1コマンド1接続で実行する。
     *
     * @param mac イヤホンの MAC アドレス。
     * @param modelCode 機種コード。
     * @param block 同じチャネルで複数のコマンドを送る処理。
     */
    private suspend fun <T> withChannel(
        mac: String,
        modelCode: String,
        block: suspend (CommandChannel) -> T,
    ): T {
        // 接続そのものに失敗したら、1コマンド1接続でも同じように失敗する。
        // ここで例外を握りつぶして fallback すると、失敗までの待ち時間が
        // 2 倍になるだけなので、そのまま呼び出し元へ返す（Issue #53）。
        val session = transport.openSession(mac, modelCode)
        if (session == null) {
            logger("1コマンド1接続で実行する")
            return block(directChannel(mac, modelCode))
        }
        logger("接続を使い回す")
        return try {
            block(session)
        } finally {
            runCatching { session.close() }
        }
    }

    /** 1コマンド1接続のチャネル。 */
    private fun directChannel(mac: String, modelCode: String): CommandChannel =
        CommandChannel { packet, expectedCommand, timeoutMillis ->
            transport.exchange(mac, modelCode, packet, expectedCommand, timeoutMillis)
        }

    /** 開始からの経過ミリ秒。 */
    private fun elapsedMillis(startedAt: Long): Long =
        (System.nanoTime() - startedAt) / 1_000_000L

    private suspend fun fetchDevices(channel: CommandChannel): DeviceListSnapshot? {
        val packet = SoundcoreProtocol.buildPacket(SoundcoreProtocol.Cmd.GET_DEVICES)
        val frames = channel.exchange(
            packet = packet,
            expectedCommand = SoundcoreProtocol.Rsp.DUAL_DEVICES,
            timeoutMillis = timeoutMillis,
        )

        val chunks = frames
            .filter { SoundcoreProtocol.commandOf(it) == SoundcoreProtocol.Rsp.DUAL_DEVICES }
            .map { SoundcoreProtocol.decodeDeviceList(SoundcoreProtocol.bodyOf(it)) }

        if (chunks.isEmpty()) return null

        val snapshot = DeviceListAssembler.assemble(chunks)
        if (!snapshot.isComplete) {
            logger(
                "接続先一覧が不完全: ${snapshot.receivedCount}/${snapshot.expectedTotal} パケット",
            )
        }
        // 1件も取れていない場合は失敗として扱う（空の一覧と区別する）。
        if (snapshot.devices.isEmpty() && snapshot.expectedTotal > 0) return null
        return snapshot
    }

    /**
     * 完全に取得できた一覧だけを返す。
     *
     * 切り替えの判断（切断対象の選択・接続成功の判定）に使う。
     * 不完全な一覧では判断しない。
     */
    private suspend fun fetchCompleteDevices(
        channel: CommandChannel,
    ): List<RawDevice>? = fetchDevices(channel)?.completeOrNull()

    /** 応答を待たないコマンドを送る。 */
    private suspend fun sendCommand(
        channel: CommandChannel,
        command: ByteArray,
        body: ByteArray,
    ) {
        val packet = SoundcoreProtocol.buildPacket(command, body)
        val frames = channel.exchange(
            packet = packet,
            expectedCommand = null,
            timeoutMillis = timeoutMillis,
        )
        // 応答の内容を記録する。イヤホンが要求を拒否した場合、ここに理由が現れる。
        // body には MAC・端末名が含まれるため、長さだけを残す。
        frames.forEach { frame ->
            val cmd = SoundcoreProtocol.commandOf(frame)
            logger("応答 cmd=%04X %s".format(cmd, LogRedaction.body(SoundcoreProtocol.bodyOf(frame))))
        }
    }

    /**
     * 接続が維持されているかを確認する。
     *
     * 「接続中」と報告された直後に切れる現象があるため、少し待ってから
     * 一覧を読み直す。待たずに判定すると、まだ切断が反映されていない
     * 瞬間を見て「維持されている」と誤認する。
     *
     * @return 接続中なら true、切断中または一覧に無ければ false、
     *   一覧を取得できず判断できなければ null。
     */
    private suspend fun retentionAt(
        channel: CommandChannel,
        targetId: String,
    ): Boolean? {
        delay(retentionSettleMillis)
        val current = fetchCompleteDevices(channel) ?: return null
        val entry = current.firstOrNull { it.mac.equals(targetId, ignoreCase = true) }
            ?: return false
        return entry.connected
    }

    /**
     * 指定した接続先が実際に切断されるまで待つ。
     *
     * イヤホンは切断要求を受けてから一覧に反映するまで時間がかかる。
     * 1回だけ確認すると、まだ反映されていない瞬間を見て「切断できなかった」と
     * 誤判定し、無駄に次の候補へ進んでしまう（切り替えが不安定になる原因）。
     *
     * **通信が途切れた場合を区別する。** 操作元（この端末）を切ってしまうと
     * 以降の一覧取得がすべて失敗する。これを「まだ接続中」と扱って次の候補へ
     * 進むと、通信できないまま無駄に処理を続けることになる。
     *
     * @return 確認結果。
     */
    private suspend fun awaitDisconnected(
        channel: CommandChannel,
        targetId: String,
    ): DisconnectOutcome {
        var consecutiveFailures = 0
        for (attempt in 0 until DISCONNECT_CONFIRM_ATTEMPTS) {
            delay(
                if (attempt == 0) disconnectSettleMillis else disconnectRetryIntervalMillis,
            )
            // 完全な一覧でしか切断を確認しない。部分取得では
            // 「一覧に無い＝切断された」と誤認する恐れがある。
            val current = fetchCompleteDevices(channel)
            if (current == null) {
                consecutiveFailures++
                logger("切断確認${attempt + 1}回目: 一覧を取得できない (${consecutiveFailures}回連続)")
                // 連続して取得できないなら、通信が途切れたと判断する。
                if (consecutiveFailures >= LOST_CONNECTION_THRESHOLD) {
                    return DisconnectOutcome.LOST_CONNECTION
                }
                continue
            }
            consecutiveFailures = 0
            val stillConnected = current
                .firstOrNull { it.mac.equals(targetId, ignoreCase = true) }
                ?.connected
            logger("切断確認${attempt + 1}回目: まだ接続中=$stillConnected")
            if (stillConnected == false) return DisconnectOutcome.DISCONNECTED
        }
        return DisconnectOutcome.STILL_CONNECTED
    }

    /** 切断確認の結果。 */
    private enum class DisconnectOutcome {
        /** 切断を確認できた。 */
        DISCONNECTED,

        /** まだ接続中のまま。別の候補を試す。 */
        STILL_CONNECTED,

        /** 一覧を取得できなくなった。操作元を切った可能性がある。 */
        LOST_CONNECTION,
    }

    companion object {
        /** Liberty 4 NC (A3947) の機種 ID。 */
        const val MODEL_ID = "liberty-4-nc"

        /** Space A40 (A3936) の機種 ID。 */
        const val SPACE_A40_MODEL_ID = "space-a40"

        /**
         * 接続後に状態を確認する回数。
         *
         * イヤホンが接続を確立するまで数秒かかるため、1回の確認では
         * 反映前の状態を見て「失敗」と誤判定し得る。
         *
         * 0.2 秒後に1回目、以降 0.25 秒間隔で最大 24 回（約 6 秒）。
         * 実機（Space A40）では接続の反映に 5 秒近くかかることがあるため、
         * 打ち切りまでの長さは従来（最大 9 秒）より短くしつつ、失敗と誤判定
         * しない範囲に収めている（Issue #53）。
         */
        const val CONFIRM_ATTEMPTS = 24

        /**
         * 切断を確認する回数。
         *
         * 切断の反映には時間がかかる。1回で諦めると誤判定するため複数回見る。
         * 1.5 秒後に1回目、以降 0.4 秒間隔で最大 10 回（約 5 秒）。
         */
        const val DISCONNECT_CONFIRM_ATTEMPTS = 10

        /**
         * 一覧の取得が連続で失敗したら「通信が途切れた」と判断する回数。
         *
         * 操作元（この端末）を切ると、以降の一覧取得がすべて失敗する。
         * 1回の失敗では一時的な問題と区別できないため、連続を条件にする。
         */
        const val LOST_CONNECTION_THRESHOLD = 2
    }
}

/** プロトコルの生データをドメインの接続先に変換する。 */
internal fun RawDevice.toTarget(
    thisDeviceId: String? = null,
    thisDeviceName: String? = null,
): MultipointTarget = MultipointTarget(
    id = mac,
    displayName = name.ifBlank { mac },
    kind = guessKind(name),
    status = if (connected) ConnectionStatus.CONNECTED else ConnectionStatus.DISCONNECTED,
    // この端末自身かどうか。MAC が取れない環境では表示名で照合する。
    // どちらも無ければ断定せず false のままにする。
    isThisDevice = when {
        thisDeviceId != null -> MacAddress.sameDevice(mac, thisDeviceId)
        thisDeviceName != null -> name.equals(thisDeviceName, ignoreCase = true)
        else -> false
    },
)

/**
 * 表示名から端末種別を推定する。
 *
 * あくまで表示の補助であり、判定できなければ [TargetKind.UNKNOWN] にする。
 * 短い部分一致（"pc" など）は "LAPTOP-B" のような名前を誤判定するため、
 * 単語境界を意識した手掛かりだけを使う。
 */
internal fun guessKind(name: String): TargetKind {
    val lower = name.lowercase()
    return when {
        lower.contains("pad") || lower.contains("tab") -> TargetKind.TABLET
        lower.contains("desktop") || lower.contains("laptop") ||
            lower.contains("tower") || lower.contains("windows") -> TargetKind.PC
        lower.contains("phone") || lower.contains("reno") ||
            lower.contains("pixel") || lower.contains("galaxy") -> TargetKind.PHONE
        else -> TargetKind.UNKNOWN
    }
}







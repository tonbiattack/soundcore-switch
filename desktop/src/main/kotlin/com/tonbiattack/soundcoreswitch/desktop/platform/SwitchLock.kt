package com.tonbiattack.soundcoreswitch.desktop.platform

import com.tonbiattack.soundcoreswitch.domain.adapter.MultipointAdapter
import com.tonbiattack.soundcoreswitch.domain.model.EarbudsDevice
import com.tonbiattack.soundcoreswitch.domain.model.FailureReason
import com.tonbiattack.soundcoreswitch.domain.model.MultipointTarget
import com.tonbiattack.soundcoreswitch.domain.model.SwitchResult
import com.tonbiattack.soundcoreswitch.domain.model.TargetListResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException

/** 排他制御の結果。 */
sealed interface LockResult<out T> {
    /** 取得できて、[value] を返した。 */
    data class Acquired<T>(val value: T) : LockResult<T>

    /** 他の操作が実行中で取得できなかった。 */
    data object Busy : LockResult<Nothing>
}

/**
 * イヤホンとの通信を1つに制限する排他制御（Windows 版）。
 *
 * イヤホンとは RFCOMM の接続を共有する。画面・CLI・トレイが同時に操作すると
 * 応答が混ざり、誤った接続先を切断する恐れがある。そこで、
 * ファイルロックでプロセスをまたいだ排他を取る（画面と CLI は別プロセス）。
 *
 * ロックは操作の間だけ保持し、常時接続はしない。取得できなければ待たずに
 * [LockResult.Busy] を返し、呼び出し側が「実行中」として扱う。
 *
 * @param file ロックファイル。`%APPDATA%\SoundcoreSwitch\switch.lock`。
 */
class SwitchLock(private val file: File) {

    /**
     * 同一プロセス内の排他。
     *
     * 同じ JVM では同じファイルのロックを重ねて取れないため（[OverlappingFileLockException]）、
     * まずコルーチン間で直列化してからファイルロックを取る。
     */
    private val mutex = Mutex()

    /**
     * ロックを取って [block] を実行する。
     *
     * @param timeoutMillis 取得できるまで待つ時間。0 なら待たない。
     */
    suspend fun <T> withExclusive(timeoutMillis: Long = 0, block: suspend () -> T): LockResult<T> {
        val acquired = if (timeoutMillis <= 0) {
            mutex.tryLock()
        } else {
            withTimeoutOrNull(timeoutMillis) {
                mutex.lock()
                true
            } ?: false
        }
        if (!acquired) return LockResult.Busy

        try {
            when (val attempt = tryAcquireFileLock()) {
                FileLockAttempt.Busy -> return LockResult.Busy
                // ロックファイルを作れない環境でも、同一プロセス内の排他だけは維持する。
                // ファイルロックが取れないことを理由に操作を止めない（画面の操作感を優先）。
                FileLockAttempt.Unavailable -> return LockResult.Acquired(block())
                is FileLockAttempt.Held -> {
                    try {
                        return LockResult.Acquired(block())
                    } finally {
                        releaseFileLock(attempt)
                    }
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    /** ファイルロックを取得する。 */
    private fun tryAcquireFileLock(): FileLockAttempt {
        val channel = try {
            val parent = file.parentFile
            if (parent != null && !parent.isDirectory) parent.mkdirs()
            RandomAccessFile(file, "rw").channel
        } catch (e: Exception) {
            return FileLockAttempt.Unavailable
        }

        val lock = try {
            channel.tryLock()
        } catch (e: OverlappingFileLockException) {
            // 同じ JVM の別インスタンスが既に持っている。インスタンスをまたいだ排他は
            // プロセス内 Mutex では効かないため、ここで確実に止める。
            runCatching { channel.close() }
            return FileLockAttempt.Busy
        } catch (e: Exception) {
            runCatching { channel.close() }
            return FileLockAttempt.Unavailable
        }

        if (lock == null) {
            // 別プロセスが保持している。
            runCatching { channel.close() }
            return FileLockAttempt.Busy
        }
        return FileLockAttempt.Held(channel, lock)
    }

    private fun releaseFileLock(held: FileLockAttempt.Held) {
        runCatching { held.lock.release() }
        runCatching { held.channel.close() }
    }

    private sealed interface FileLockAttempt {
        class Held(val channel: FileChannel, val lock: FileLock) : FileLockAttempt
        data object Busy : FileLockAttempt
        data object Unavailable : FileLockAttempt
    }
}

/**
 * アダプタの呼び出しを [SwitchLock] で直列化する。
 *
 * 画面（GUI）と CLI は同じイヤホンを共有するため、どちらもこのデコレータを通す。
 * 取得できなかった場合は [FailureReason.Busy] を返し、成功として扱わない。
 */
class LockedMultipointAdapter(
    private val delegate: MultipointAdapter,
    private val lock: SwitchLock,
) : MultipointAdapter {

    override val modelId: String
        get() = delegate.modelId

    override suspend fun readTargets(device: EarbudsDevice): TargetListResult =
        when (val result = lock.withExclusive { delegate.readTargets(device) }) {
            is LockResult.Acquired -> result.value
            LockResult.Busy -> TargetListResult.Unavailable(FailureReason.Busy)
        }

    override suspend fun switchTo(
        device: EarbudsDevice,
        target: MultipointTarget,
        disconnectCandidateId: String?,
    ): SwitchResult =
        when (val result = lock.withExclusive { delegate.switchTo(device, target, disconnectCandidateId) }) {
            is LockResult.Acquired -> result.value
            LockResult.Busy -> SwitchResult.Failed(FailureReason.Busy)
        }
}

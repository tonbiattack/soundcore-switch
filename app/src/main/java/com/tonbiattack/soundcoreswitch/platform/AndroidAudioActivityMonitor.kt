package com.tonbiattack.soundcoreswitch.platform

import android.content.Context
import android.media.AudioManager
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivityMonitor

/**
 * Android の音声状態を [AudioManager] から読む。
 *
 * 通話中かどうかは [AudioManager.getMode] で判定する。再生中かどうかは
 * [AudioManager.isMusicActive] で判定する。
 *
 * **取りこぼしを「再生していない」と断定しない。** 取得に失敗した場合は
 * [AudioActivity.Unknown] を返し、自動切り替えは安全側（実行しない）に倒す。
 */
class AndroidAudioActivityMonitor(private val context: Context) : AudioActivityMonitor {

    override fun current(): AudioActivity {
        val manager = context.getSystemService(AudioManager::class.java)
            ?: return AudioActivity.Unknown
        return try {
            when (manager.mode) {
                AudioManager.MODE_IN_CALL,
                AudioManager.MODE_IN_COMMUNICATION,
                -> AudioActivity.InCall
                else -> if (manager.isMusicActive) AudioActivity.Playing else AudioActivity.Idle
            }
        } catch (e: Exception) {
            // 取得できないだけで切断とは限らない。不明として扱う。
            AudioActivity.Unknown
        }
    }
}

package com.tonbiattack.soundcoreswitch.desktop.platform

import com.tonbiattack.soundcoreswitch.domain.model.AudioActivity
import com.tonbiattack.soundcoreswitch.domain.model.AudioActivityMonitor

/**
 * Windows の音声状態。
 *
 * **いまは常に「不明」を返す。** 既定のサウンド出力が通話に使われているかを
 * 判定するには Core Audio API（IAudioSessionManager2）を叩く必要があり、
 * 実機での検証がまだできていない。推測で「再生していない」と答えると、
 * 通話中に接続先を切り替えてしまう恐れがあるため、安全側に倒す。
 *
 * 「不明」のあいだ自動切り替えは実行しない（設定で明示的に許可した場合を除く）。
 * 対応するときは、この object をクラス化して Core Audio の判定を実装し、
 * 実機で通話・再生・無音の3状態を確認したうえで既定を変える。
 */
internal object WindowsAudioActivityMonitor : AudioActivityMonitor {
    override fun current(): AudioActivity = AudioActivity.Unknown
}

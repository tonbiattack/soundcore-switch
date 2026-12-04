package com.tonbiattack.soundcoreswitch.domain.model

/**
 * 自動切り替えの設定。
 *
 * 既定は**無効**。有効にしない限り、従来どおり手動で切り替える。
 */
data class AutoSwitchSettings(
    val enabled: Boolean = false,
    /**
     * 通話・再生中かどうかを取得できない環境で自動切り替えを実行するか。
     *
     * 既定は false（安全側）。取得できない環境（Windows など）では、
     * 音声を止めないために自動切り替えを行わない。
     */
    val runWhenAudioStateUnknown: Boolean = false,
) {
    /** 自動切り替えが有効か。 */
    val isActive: Boolean
        get() = enabled
}

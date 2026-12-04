package com.tonbiattack.soundcoreswitch.domain.model

/**
 * 端末の音声状態。
 *
 * イヤホンの通話・再生状態をプロトコルから取得する手段は無いため
 * （`docs/RESEARCH.md` §9.2）、プラットフォーム API で取れた範囲だけを使う。
 * 取れない場合は [Unknown] とし、「止めない」側に倒す。
 */
enum class AudioActivity {
    /** 通話も再生もしていない。 */
    Idle,

    /** 再生中。 */
    Playing,

    /** 通話中。 */
    InCall,

    /** 取得できない、または判定できない。 */
    Unknown,
    ;

    /** 自動切り替えを控えるべき状態か。 */
    val isBusy: Boolean
        get() = this == Playing || this == InCall
}

/** 音声状態の取得。プラットフォームごとに実装する。 */
fun interface AudioActivityMonitor {
    fun current(): AudioActivity
}

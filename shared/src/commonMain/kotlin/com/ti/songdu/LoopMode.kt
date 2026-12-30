package com.ti.songdu

import kotlin.jvm.JvmStatic

/**
 * 循环三态（UI 简化 v1.46.0 起；纯逻辑，安卓与苹果共用）。
 *
 * 底层仍是两份既有偏好：reader_prefs/loop（循环开关）＋reader_prefs/loopScope
 * （book/chapter 范围）。界面上原来分成两颗钮（「循环 开/关」＋「整书/单章循环」），
 * 现合成一颗三态钮：点一下依次 关 → 整书 → 单章 → 关。
 * 范围在「关」态下照旧保留（关→再开回到整书，是界面约定；范围偏好本身只在
 * 切到「单章」或「整书」时才写），所以 of() 遇到 loop=false 一律视为 OFF。
 */
enum class LoopMode {
    OFF, BOOK, CHAPTER;

    /** 三态钮点一下的去向 */
    fun next(): LoopMode = when (this) {
        OFF -> BOOK
        BOOK -> CHAPTER
        CHAPTER -> OFF
    }

    fun loopOn(): Boolean = this != OFF

    /** 范围偏好要写成的值；OFF 时返回 null＝不改范围偏好 */
    fun scopeChapterOrNull(): Boolean? = if (this == OFF) null else this == CHAPTER

    /** 钮上的极简字样（亮起＝开，不写「开/关」） */
    fun chipLabel(): String = if (this == CHAPTER) "单章" else "循环"

    /** 切换后的一句提示 */
    fun toast(): String = when (this) {
        BOOK -> "整书循环"
        CHAPTER -> "单章循环"
        OFF -> "循环已关"
    }

    companion object {
        @JvmStatic
        fun of(loopOn: Boolean, scopeChapter: Boolean): LoopMode = when {
            !loopOn -> OFF
            scopeChapter -> CHAPTER
            else -> BOOK
        }
    }
}

package com.ti.songdu;

/**
 * 循环三态（UI 简化 v1.46.0 起；纯逻辑、无 Android 依赖，可桌面单测）。
 *
 * 底层仍是两份既有偏好：reader_prefs/loop（循环开关）＋reader_prefs/loopScope
 * （book/chapter 范围）。界面上原来分成两颗钮（「循环 开/关」＋「整书/单章循环」），
 * 现合成一颗三态钮：点一下依次 关 → 整书 → 单章 → 关。
 * 范围在「关」态下照旧保留（关→再开回到整书，是界面约定；范围偏好本身只在
 * 切到「单章」或「整书」时才写），所以 of() 遇到 loop=false 一律视为 OFF。
 */
public enum LoopMode {
    OFF, BOOK, CHAPTER;

    public static LoopMode of(boolean loopOn, boolean scopeChapter) {
        if (!loopOn) return OFF;
        return scopeChapter ? CHAPTER : BOOK;
    }

    /** 三态钮点一下的去向 */
    public LoopMode next() {
        switch (this) {
            case OFF: return BOOK;
            case BOOK: return CHAPTER;
            default: return OFF;
        }
    }

    public boolean loopOn() {
        return this != OFF;
    }

    /** 范围偏好要写成的值；OFF 时返回 null＝不改范围偏好 */
    public Boolean scopeChapterOrNull() {
        if (this == OFF) return null;
        return this == CHAPTER;
    }

    /** 钮上的极简字样（亮起＝开，不写「开/关」） */
    public String chipLabel() {
        return this == CHAPTER ? "单章" : "循环";
    }

    /** 切换后的一句提示 */
    public String toast() {
        switch (this) {
            case BOOK: return "整书循环";
            case CHAPTER: return "单章循环";
            default: return "循环已关";
        }
    }
}

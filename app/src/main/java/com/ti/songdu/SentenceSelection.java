package com.ti.songdu;

/**
 * 阅读页「选句模式」的选区规则（纯逻辑，无 Android 依赖，桌面 harness 直驱）。
 *
 * 用户定版（原型「弦歌 · 选句模式 UI 实例」）：
 *  - 普通阅读：点一句＝从这句播放（不归本类管）；长按一句＝进入选句模式、选中这一句；
 *  - 选句模式里点按不跳播放，只改选区，选区永远是连续的一段 [first, last]：
 *    点在选区前／后＝选区连到那一句；点选区末句＝往回缩一句；点选区首句＝首句往后缩一句；
 *    只剩一句时再点它不变（退出靠「完成」或返回键）；点选区中间不变。
 *  - 退出选句模式＝选区清空。
 */
public final class SentenceSelection {

    private int first = -1, last = -1;

    public boolean active() { return first >= 0; }

    public int first() { return first; }

    public int last() { return last; }

    public int count() { return active() ? last - first + 1 : 0; }

    public boolean contains(int i) { return active() && i >= first && i <= last; }

    /** 长按：未在选句模式时进入并选中这一句；已在选句模式时按点按处理 */
    public boolean longPress(int i) {
        if (i < 0) return false;
        if (!active()) {
            first = last = i;
            return true;
        }
        return tap(i);
    }

    /** 选句模式里点按一句；返回选区是否变了 */
    public boolean tap(int i) {
        if (!active() || i < 0) return false;
        if (i < first) { first = i; return true; }
        if (i > last) { last = i; return true; }
        if (last == first) return false;
        if (i == last) { last--; return true; }
        if (i == first) { first++; return true; }
        return false;
    }

    /** 选区钳在 [0, size) 内（换书、内容重载后防越界）；钳空则退出 */
    public void clamp(int size) {
        if (!active()) return;
        if (size <= 0 || first >= size) { clear(); return; }
        if (last >= size) last = size - 1;
    }

    public void clear() { first = last = -1; }
}

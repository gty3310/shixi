package com.ti.songdu

import kotlin.math.max
import kotlin.math.min

/**
 * 导入阅读器第 4 步（DESIGN §3.4）：朗读源的句坐标（纯逻辑，安卓与苹果共用）。
 *
 * 音频源的坐标是毫秒，朗读源的坐标是句序号。PassMonitor 的判定只有一处、不改，
 * 朗读源只是把坐标换过去：章界＝各章句数的累计，末句起点＝该章第 n−1 句。
 *
 * 为了让 PassMonitor 现成的毫秒口径（章尾区宽 500–2000、改速假回跳 1500 的防抖）
 * 在句坐标下仍然成立，每句占一段固定宽度 [UNIT]（10000）：第 i 句的句首是
 * i×UNIT，句内进度 frac∈[0,1) 落在这一段里。UNIT 大于章尾区上限 2000，章尾区
 * 因而总在末句之内——「听进章尾区」＝末句读到后 20% 之后，与音频的含义一致。
 *
 * 句号是阅读页 Book 的局部句号（导入文档整本即一个 Book，与整本句号相同）。
 */
class SentenceCoord(
    /** 各章句数（允许 0：空章是零宽，PassMonitor 会越过它） */
    chapterSentenceCounts: IntArray?,
) {
    /** 各章首句的句号；chStart[n] = 总句数 */
    private val chStart: IntArray

    init {
        val counts = chapterSentenceCounts ?: IntArray(0)
        chStart = IntArray(counts.size + 1)
        for (i in counts.indices) chStart[i + 1] = chStart[i] + max(0, counts[i])
    }

    fun chapterCount(): Int = chStart.size - 1

    fun total(): Int = chStart[chStart.size - 1]

    fun chapterStart(ch: Int): Int = chStart[ch]

    /** 该章末句之后的句号（不含） */
    fun chapterEnd(ch: Int): Int = chStart[ch + 1]

    /** 句号所在章；越界钳到首/末章；没有章返回 -1 */
    fun chapterOf(flat: Int): Int {
        val n = chapterCount()
        if (n == 0) return -1
        for (i in 0 until n) if (flat < chStart[i + 1]) return i
        return n - 1
    }

    /** 句坐标 → PassMonitor 位置：句首 flat×UNIT，句内进度 frac 钳在 [0,1) */
    fun pos(flat: Int, frac: Double): Long {
        val f = if (frac < 0) 0.0 else min(frac, 0.9999)
        return flat * UNIT + (f * UNIT).toLong()
    }

    /** PassMonitor 位置 → 句号 */
    fun flatOf(pos: Long): Int = max(0L, pos / UNIT).toInt()

    /** 各章起点（PassMonitor.loadTrack 的 startMs） */
    fun starts(): LongArray = LongArray(chapterCount()) { chStart[it] * UNIT }

    /** 各章终点（不含）＝下一章起点 */
    fun ends(): LongArray = LongArray(chapterCount()) { chStart[it + 1] * UNIT }

    /** 各章末句起点（末句门的数据面）；空章为 -1 */
    fun lastStarts(): LongArray = LongArray(chapterCount()) {
        if (chStart[it + 1] > chStart[it]) (chStart[it + 1] - 1) * UNIT else -1L
    }

    companion object {
        const val UNIT: Long = 10_000L
    }
}

package com.ti.songdu

import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.min
import kotlin.uuid.Uuid

/**
 * 一遍是否完成的唯一判定（纯逻辑，安卓与苹果共用，桌面 harness 直驱本类）。
 *
 * 旧实现把「这一遍听完了」拆在三处：每 250ms 看播放位置有没有越过章尾、
 * 整条音频的播完回调、跟读自己的收尾。三处各写各的账，而且播完回调还会被
 * 「先把注念完」整段推迟——用户在这段空档里暂停、切到下一章、或进程被系统
 * 杀掉，这一遍就丢了。论语每篇是单独一条音频、章尾几乎贴着音频结尾，采样
 * 经常来不及越界，只能靠那次会被推迟的回调，所以按章听特别容易漏。
 *
 * 本类只回答「要不要记」，不负责去哪一首、也不负责落盘：
 *  - 从章身里听进来（armed）之后，位置到达章尾、整条音频自然结束、
 *    或已经听进章尾区就切走，都是同一遍，只报一次；
 *  - 拖到章尾附近才开始播的，不算（没听过这一章）；
 *  - 同一遍的键稳定，重复把「播完」送进来不会再报第二次。
 * 界面在前台、在后台、阅读页还是主页播放条，都不参与判定。
 *
 * v1.40.0 末句门（用户口径：播完本章最后一句才算一遍，与从哪一句开始无关）：
 * 章身/章尾的旧分界是固定时间尾线（章长 1/10、钳 500–2000ms），可末句常长于
 * 2 秒——末句句身被当成章身：一章记过之后把进度拖回末句里重播末句，会再记
 * 一遍；从末句句身中段起播、只听末句后半段，也会记。改以「最后一句的起点」
 * 为界（每章末句起点由调用方随章界表一并给出）：本次 attempt 必须实际播放
 * 经过末句起点（在末句起点或其之前进入本章、且顺播越过该点，或播放位置
 * 到达过末句起点或其之前），章事件才放行。三处出事件点（采样越尾、整轨
 * 播完、听进章尾切走）与快照补记走同一道门；没有末句数据的曲目回落旧口径
 * （只看 armed）。曲目事件不加此门（拖到结尾：曲目仍记、章不记，旧口径）。
 *
 * v1.46.1 去重键不变式（Bug 乙主因修复）：去重键必须同时满足「同一遍稳定」
 * 与「不同遍唯一」。旧键由 sessionId（自 v1.35.0 起永久沿用）＋attempt（每次
 * 装载归 1）／playId（每进程从头数）拼成，而去重集合是永久的——第二天再听、
 * 同进程切篇回来再听，键与历史完全相同，事件在记账入口被静默丢弃（自
 * v1.35.0 起的自动遍数大量丢失且无记录可补）。改法：每开一遍新的（装载、
 * 跨章、回绕、拖回重听——即旧计数器自增的每一处）生成一个新 passId（UUID），
 * 键只由 passId＋书/曲目标识组成；同一遍内的采样越尾、播完回调、切走补记
 * 共用同一 passId，幂等不破；崩溃补记用快照里存的现成键，不受影响。
 * sessionId/attempt/playId 保留在快照里作诊断与兼容，不再承担唯一性。
 */
class PassMonitor {

    /** 一次应当落账的完成。chapter=false 表示整条音频一遍（曲目账）。 */
    class Event(
        @JvmField val chapter: Boolean,
        /** 章事件为全局章序号；曲目事件为 -1 */
        @JvmField val chapterIndex: Int,
        @JvmField val dedupKey: String?,
        @JvmField val bookId: String?,
        @JvmField val trackId: String?,
    )

    /**
     * 可落盘的听读现场。不是遍数账：只记住「这一遍听到哪、记过没有」，
     * 进程被杀掉之后靠它把已经听进章尾区、还没来得及落账的那一遍补上。
     */
    class Snapshot {
        @JvmField var sessionId: String? = ""
        @JvmField var trackId: String? = ""
        @JvmField var bookId: String? = ""
        @JvmField var globalOffset: Int = 0
        @JvmField var chapter: Int = -1
        @JvmField var attempt: Int = 1
        @JvmField var playId: Int = 1
        /** v1.46.1：本遍的 passId（诊断用；补记走 chapterKey/trackKey 现成键） */
        @JvmField var passId: String? = ""
        @JvmField var armed: Boolean = false
        @JvmField var tail: Boolean = false
        @JvmField var chapterEmitted: Boolean = false
        @JvmField var trackEmitted: Boolean = false
        @JvmField var single: Boolean = false
        @JvmField var pos: Long = -1L
        @JvmField var date: String? = ""
        @JvmField var chapterKey: String? = ""
        @JvmField var trackKey: String? = ""
        /** 补记过的那一章：下次若还停在这一章的章尾，不要把同一遍再记一回 */
        @JvmField var sealedTrack: String? = ""
        @JvmField var sealedChapter: Int = -1

        /** v1.40.0 末句门现场：本 attempt 是否实际播放经过末句起点。
         *  lsKnown=false 表示旧快照/无末句数据，按旧口径（只看 armed）补记。 */
        @JvmField var lsPlayed: Boolean = false
        @JvmField var lsKnown: Boolean = false

        fun chapterDue(): Boolean {
            return tail && armed && !chapterEmitted && (!lsKnown || lsPlayed)
                    && !chapterKey.isNullOrEmpty()
                    && !bookId.isNullOrEmpty() && chapter >= 0
        }

        fun trackDue(): Boolean {
            return single && tail && armed && !trackEmitted
                    && !trackKey.isNullOrEmpty()
                    && !trackId.isNullOrEmpty()
        }
    }

    private var sessionId: String = "s0"
    private var trackId: String = ""
    private var bookId: String = ""
    private var globalOffset: Int = 0
    private var starts: LongArray = LongArray(0)
    private var ends: LongArray = LongArray(0)
    /** 每章最后一句（有声句）的起点，未知为 -1；与 starts/ends 同下标 */
    private var lastStarts: LongArray = LongArray(0)
    private var cur: Int = -1
    private var armed: Boolean = false
    private var attempt: Int = 1
    private var playId: Int = 0
    /** v1.46.1：当前这一遍的唯一标识（UUID）。每开一遍新的就换一个，
     *  去重键由它拼成——键代表「这一遍」本身，不再由短命计数器拼凑。 */
    private var passId: String = ""
    private var chapterEmitted: Boolean = false
    private var trackEmitted: Boolean = false
    private var tail: Boolean = false
    /** v1.40.0：本 attempt 是否已实际播放经过当前章的末句起点 */
    private var lsPlayed: Boolean = false
    /** v1.40.0：本 attempt 进入当前章的落点（seek/装载/回绕/跨章），-1 为无 */
    private var lsEntryPos: Long = -1L
    private var lastPos: Long = -1L
    private var tailDate: String = ""
    private var live: Boolean = false
    private var revision: Int = 0

    fun setSession(sessionId: String?) {
        if (sessionId != null && sessionId.isNotEmpty()) this.sessionId = sessionId
    }

    /** 开一遍新的：换一个新的 passId，去重键随之全新。旧实现里 attempt/playId
     *  自增的每一处（装载、跨章、回绕、拖回重听）都调它——那些地方正是
     *  「一遍新的开始」的位置。同一遍之内绝不调用，幂等靠它保住。 */
    private fun newPass() {
        passId = Uuid.random().toString()
        touch()
    }

    fun sessionId(): String = sessionId

    fun isLive(): Boolean = live

    fun sameTrack(id: String?): Boolean {
        return live && id != null && id == trackId
    }

    fun revision(): Int = revision

    /**
     * 装上一条音频的章界。空表表示这条音频没有章节（只可能产生曲目一遍）。
     * 不在这里记任何一遍——切走之前的那条要由调用方先问 onLeave。
     */
    fun loadTrack(trackId: String?, bookId: String?, globalOffset: Int, startMs: LongArray?, endMs: LongArray?) {
        loadTrack(trackId, bookId, globalOffset, startMs, endMs, null)
    }

    /**
     * v1.40.0：带每章末句起点的装载（末句门的数据面，与章界表同一份内容数据）。
     * lastSentenceStartMs 与 startMs/endMs 同下标，某章未知填 -1（该章回落旧口径）；
     * 整表为 null 表示本曲目无末句数据，全部回落旧口径。
     */
    fun loadTrack(trackId: String?, bookId: String?, globalOffset: Int, startMs: LongArray?, endMs: LongArray?, lastSentenceStartMs: LongArray?) {
        this.trackId = trackId ?: ""
        this.bookId = bookId ?: ""
        this.globalOffset = max(0, globalOffset)
        val from = startMs ?: LongArray(0)
        val to = endMs ?: LongArray(0)
        val n = min(from.size, to.size)
        starts = LongArray(n)
        ends = LongArray(n)
        lastStarts = LongArray(n)
        for (i in 0 until n) {
            starts[i] = from[i]
            ends[i] = to[i]
            lastStarts[i] = if (lastSentenceStartMs != null && i < lastSentenceStartMs.size) {
                lastSentenceStartMs[i]
            } else {
                -1L
            }
        }
        cur = -1
        armed = false
        attempt = 1
        playId++
        newPass()
        chapterEmitted = false
        trackEmitted = false
        tail = false
        lsPlayed = false
        lsEntryPos = -1L
        lastPos = -1L
        tailDate = ""
        live = true
        touch()
    }

    /** 当前章有没有末句数据（没有就回落旧口径，只看 armed）。 */
    private fun lsKnown(i: Int): Boolean {
        return i >= 0 && i < lastStarts.size && lastStarts[i] >= 0
    }

    /** 末句门：无末句数据恒放行；有数据时本 attempt 必须已播放经过末句起点。 */
    private fun chapterGateOk(): Boolean {
        return !lsKnown(cur) || lsPlayed
    }

    /**
     * 末句经过的认定（只认播放中的位置，暂停/念注采样不算）：
     * 播放位置到达过末句起点或其之前；或本 attempt 以 seek/装载/回绕落在
     * 末句起点或其之前、随后顺播（采样栅格跳过起点本身也算经过）。
     */
    private fun notePlayingPos(pos: Long) {
        if (lsPlayed || cur < 0 || !lsKnown(cur)) return
        val ls = lastStarts[cur]
        if (pos <= ls || (lsEntryPos >= 0 && lsEntryPos <= ls && pos >= lsEntryPos)) {
            lsPlayed = true
            touch()
        }
    }

    /** 进入新的一章语境（跨章/换章 seek/回绕）：末句经过清零，落点记为入口；
     *  经过与否只由随后的播放位置认定（notePlayingPos），落点本身不算播过。 */
    private fun enterChapter(pos: Long) {
        lsPlayed = false
        lsEntryPos = pos
    }

    /**
     * 播放中的一个位置。playing=false 只记住位置（暂停、念注、识读都不记遍）。
     * 返回本次新完成的事件，通常为空。
     */
    fun onSample(pos: Long, playing: Boolean): List<Event> {
        if (!playing || ends.isEmpty()) {
            lastPos = pos
            return NONE
        }
        // 改速内部重启的 seek 可能先报一个跳回开头的假位置。那不是用户倒回去重听。
        if (lastPos >= 0 && pos + 1500 < lastPos) {
            return NONE
        }
        if (cur < 0) {
            cur = chapterFor(pos)
            armed = pos <= tailLine(cur)
            tail = false
            enterChapter(pos)
            notePlayingPos(pos)
            lastPos = pos
            touch()
            return NONE
        }
        // 末句经过的认定先于越尾判定：播放是连续的，采样只是观察——本 attempt
        // 若在末句起点或其之前进入本章、一路顺播，本拍就算越过章尾，末句也
        // 必然已经播过（采样栅格可能恰好没拍到起点本身）。
        notePlayingPos(pos)
        if (armed && !chapterEmitted && pos >= ends[cur]) {
            val out = ArrayList<Event>()
            if (chapterGateOk()) {
                addChapter(out)
                if (ends.size == 1) addTrack(out)
            }
            val land = chapterFor(pos)
            if (land != cur && pos < ends[land]) {
                cur = land
                attempt++
                newPass()
                chapterEmitted = false
                armed = pos <= tailLine(cur)
                tail = false
                enterChapter(pos)
                notePlayingPos(pos)
            } else {
                armed = false
            }
            lastPos = pos
            touch()
            return out
        }
        // 已经记过的章：位置自然走进后面的章，开始听新的一章（整本连播）
        if (chapterEmitted && cur + 1 < ends.size && pos >= ends[cur]) {
            cur = cur + 1
            // v1.46.1：零宽空章（整章无时间轴、ChapterTable 的占位）不驻留——
            // 位置已越过它就继续落后到有内容的章；停在空章上会让后面各章
            // 再也进不来（空章既不会被武装、也不会被越过）。真实章不受影响。
            while (ends[cur] <= starts[cur] && cur + 1 < ends.size && pos >= ends[cur]) {
                cur = cur + 1
                attempt++
            }
            attempt++
            newPass()
            chapterEmitted = false
            armed = pos <= tailLine(cur)
            tail = false
            enterChapter(pos)
            notePlayingPos(pos)
            lastPos = pos
            touch()
            return NONE
        }
        if (pos <= tailLine(cur)) {
            if (!chapterEmitted) {
                armed = true
                if (tail) {
                    tail = false
                    touch()
                }
            }
        } else if (armed && !chapterEmitted && pos < ends[cur]) {
            if (!tail) {
                tail = true
                touch()
            }
        }
        lastPos = pos
        return NONE
    }

    /**
     * 整条音频自然播完（播放器回调或跟读收尾）。章已经记过就不再记；
     * 曲目一遍每装载一次只记一回。没从章身听进来的，不补章（拖到结尾再播完）。
     */
    fun onTrackEnded(): List<Event> {
        val out = ArrayList<Event>()
        settleGateFromEntry()
        if (cur >= 0 && armed && !chapterEmitted && chapterGateOk()
                && ends.isNotEmpty() && posStillInside()) {
            addChapter(out)
            armed = false
        }
        addTrack(out)
        if (out.isNotEmpty()) touch()
        return out
    }

    /**
     * 用户切到别的音频或停下。只有已经听进章尾区的章才补记——
     * 听到一半就切走的不记。单章音频（论语一篇）补上的这一章同时就是这一遍曲目。
     */
    fun onLeave(): List<Event> {
        val out = ArrayList<Event>()
        settleGateFromEntry()
        if (cur >= 0 && armed && tail && !chapterEmitted && chapterGateOk()
                && ends.isNotEmpty()) {
            addChapter(out)
            if (ends.size == 1) addTrack(out)
            armed = false
            touch()
        }
        return out
    }

    /**
     * 用户拖动进度。落在章身里才武装；直接拖过章尾不记（只有自然播到那里才记）。
     * 这一遍已经记过、又明确拖回章身，才算重听，下一遍可以再记。
     */
    fun onSeek(pos: Long) {
        if (ends.isEmpty()) {
            lastPos = pos
            touch()
            return
        }
        val c = chapterFor(pos)
        if (c >= 0 && pos >= ends[c]) {
            // 拖到章尾或越过章尾：不记，也别留着「听进章尾区」让松手后的采样补记
            cur = c
            armed = false
            tail = false
            enterChapter(pos)
            lastPos = pos
            touch()
            return
        }
        if (cur < 0) {
            cur = c
            armed = pos <= tailLine(c)
            tail = false
            enterChapter(pos)
        } else if (c != cur) {
            cur = c
            attempt++
            newPass()
            chapterEmitted = false
            armed = pos <= tailLine(c)
            tail = false
            enterChapter(pos)
        } else if (pos <= tailLine(c)) {
            if (chapterEmitted || (ends.size <= 1 && trackEmitted)) {
                if (lsKnown(c) && pos > lastStarts[c]) {
                    // 已记过的一章，落点还在末句句身之内：这不是新的一遍，
                    // 只是章末回拖重播末句——记过标记原样保留，章与曲目都不再记。
                    lsEntryPos = pos
                    lastPos = pos
                    touch()
                    return
                }
                // 已记过的一章拖回章身重听：新的一遍从落点重新认定末句经过——
                // 落在末句起点或其之前、把末句整句听完，才是新的一遍。
                attempt++
                newPass()
                chapterEmitted = false
                armed = true
                tail = false
                lsPlayed = false
                lsEntryPos = pos
                if (ends.size <= 1) {
                    playId++
                    trackEmitted = false
                }
            } else {
                armed = true
                tail = false
                lsEntryPos = pos
            }
        } else if (armed) {
            // 已经从章身听进来，再快进到章尾区：这一遍还在，播到章尾照记
            tail = true
            lsEntryPos = pos
        }
        lastPos = pos
        touch()
    }

    /**
     * 同一遍换时间轴（切声）。只把位置对到新轴上，不新开一遍，也不记。
     */
    fun retarget(pos: Long) {
        if (ends.isEmpty()) {
            lastPos = pos
            touch()
            return
        }
        val c = chapterFor(max(0L, pos))
        cur = c
        lastPos = pos
        lsEntryPos = pos // 同一遍换轴：末句经过的认定按新轴落点重估，已认定者不撤
        if (!chapterEmitted && c >= 0 && pos < ends[c]) {
            armed = pos <= tailLine(c)
            tail = armed && pos > tailLine(c)
        }
        touch()
    }

    /** 单章回绕或整轨从头再播：明确的下一遍，从落点重新武装。 */
    fun rewindTo(chapter: Int, pos: Long) {
        if (ends.isEmpty()) {
            lastPos = pos
            playId++
            newPass()
            trackEmitted = false
            live = true
            touch()
            return
        }
        val ch = if (chapter < 0 || chapter >= ends.size) chapterFor(pos) else chapter
        cur = ch
        lastPos = pos
        attempt++
        newPass()
        chapterEmitted = false
        armed = pos <= tailLine(ch)
        tail = false
        enterChapter(pos)
        if (ends.size <= 1) {
            playId++
            trackEmitted = false
        }
        live = true
        touch()
    }

    /**
     * 结束类回调（整轨播完/切走）前的末句认定补拍：本 attempt 若落在末句
     * 起点或其之前进入本章、且一路播到现在，播放必然经过末句起点——采样
     * 可能恰好没拍到（末句起点到章尾不足一个采样间隔时）。只补认定，不放宽：
     * 落点在末句句身之内（拖到末句）仍不算经过。
     */
    private fun settleGateFromEntry() {
        if (lsPlayed || cur < 0 || !lsKnown(cur)) return
        if (lsEntryPos >= 0 && lsEntryPos <= lastStarts[cur]) {
            lsPlayed = true
            touch()
        }
    }

    /** 这个位置是不是还停在已补记的那一章的章尾区（续播一两秒不该再记）。 */
    fun positionInOpenTail(pos: Long, globalChapter: Int): Boolean {
        if (ends.isEmpty() || globalChapter < 0) return false
        val local = globalChapter - globalOffset
        if (local < 0 || local >= ends.size) return false
        val line = tailLine(local)
        return pos > line && pos < ends[local] + 2000
    }

    /**
     * 进程重启后，这一章已经在启动时补记过。若续播还停在同一章，
     * 把剩下的一两秒听完不要再记；已经播到后面的章则不动。
     * 用户再拖回章身重听，仍可以记新的一遍。
     */
    fun sealChapter(globalChapter: Int) {
        if (ends.isEmpty() || globalChapter < 0) return
        val local = globalChapter - globalOffset
        if (local < 0 || local >= ends.size) return
        if (cur != local) return
        chapterEmitted = true
        armed = false
        tail = false
        if (ends.size <= 1) trackEmitted = true
        touch()
    }

    fun snapshot(): Snapshot {
        val s = Snapshot()
        s.sessionId = sessionId
        s.trackId = trackId
        s.bookId = bookId
        s.globalOffset = globalOffset
        s.chapter = if (cur < 0) -1 else globalOffset + cur
        s.attempt = attempt
        s.playId = playId
        s.passId = passId
        s.armed = armed
        s.tail = tail
        s.lsPlayed = lsPlayed
        s.lsKnown = lsKnown(cur)
        s.chapterEmitted = chapterEmitted
        s.trackEmitted = trackEmitted
        s.single = ends.size <= 1 && ends.isNotEmpty()
        s.pos = lastPos
        s.date = tailDate
        s.chapterKey = if (armed && !chapterEmitted) chapterKey() else ""
        s.trackKey = trackKey()
        return s
    }

    private fun posStillInside(): Boolean {
        // 自然结束时位置可能停在章尾之前（采样没越过去），仍算这一章
        return cur >= 0 && cur < ends.size
    }

    private fun tailLine(i: Int): Long {
        return ends[i] - thresholdFor(starts[i], ends[i])
    }

    private fun chapterFor(pos: Long): Int {
        for (i in 0 until ends.size) if (pos < ends[i]) return i
        return ends.size - 1
    }

    private fun chapterKey(): String {
        if (bookId.isEmpty() || cur < 0) return ""
        return "auto|" + passId + "|" + bookId + "|" + (globalOffset + cur)
    }

    private fun trackKey(): String {
        if (trackId.isEmpty()) return ""
        return "auto|" + passId + "|" + trackId
    }

    private fun addChapter(out: MutableList<Event>) {
        val key = chapterKey()
        if (key.isEmpty() || chapterEmitted) return
        chapterEmitted = true
        tail = true
        out.add(Event(true, globalOffset + cur, key, bookId, trackId))
    }

    private fun addTrack(out: MutableList<Event>) {
        val key = trackKey()
        if (key.isEmpty() || trackEmitted) return
        trackEmitted = true
        out.add(Event(false, -1, key, bookId, trackId))
    }

    private fun touch() { revision++ }

    /** 进入章尾区时盖上「这一遍属于哪一天」（只盖一次，跨日补记仍算听的那天）。 */
    fun stampDate(date: String?) {
        if (tail && !date.isNullOrEmpty()
                && tailDate.isEmpty()) {
            tailDate = date
            touch()
        }
    }

    fun isArmed(): Boolean = armed
    fun inTail(): Boolean = tail
    fun chapterAlreadyCounted(): Boolean = chapterEmitted
    fun trackAlreadyCounted(): Boolean = trackEmitted

    companion object {
        private val NONE: List<Event> = emptyList()

        /** 与旧章界监测同一条防误计线：没从这条线之前听进来的，不算听完。 */
        @JvmStatic
        fun thresholdFor(startMs: Long, endMs: Long): Long {
            val len = max(0L, endMs - startMs)
            return min(2000L, max(500L, len / 10))
        }

        /** 启动时应当补记的事件（与现场快照同一口径，方便桌面测试不碰磁盘）。 */
        @JvmStatic
        fun eventsDue(s: Snapshot?): List<Event> {
            val out = ArrayList<Event>()
            if (s == null) return out
            if (s.chapterDue()) {
                out.add(Event(true, s.chapter, s.chapterKey, s.bookId, s.trackId))
            }
            if (s.trackDue()) {
                out.add(Event(false, -1, s.trackKey, s.bookId, s.trackId))
            }
            return out
        }
    }
}

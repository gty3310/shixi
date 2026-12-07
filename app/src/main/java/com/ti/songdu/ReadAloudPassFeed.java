package com.ti.songdu;

import java.util.ArrayList;
import java.util.List;

/**
 * 导入阅读器第 4 步：朗读源喂 PassMonitor 的句坐标接入层（纯逻辑，桌面 harness 直驱）。
 *
 * DESIGN §3.4：两种源喂同一套判定——PassMonitor 的逻辑只有一处、不改；朗读源只换坐标
 * （{@link SentenceCoord}）。本类把朗读源的几种时刻翻译成 PassMonitor 的既有调用：
 *  - 一句开始读 / 句内进度：onSample(句坐标, playing)；暂停中的进度不记（playing=false）；
 *  - 一句读完、去向为顺读的下一句（含跨章）：onSample(下一句句首)——越过章尾即出章事件，
 *    与音频「位置越过章尾」同一条路；
 *  - 去向在身后（单章循环回本章首句、整书循环回第一句）：先以章尾位置出本章事件，
 *    再 rewindTo 开一遍新的（同音频单章回绕）；
 *  - 书末读完（循环关）：onTrackEnded；
 *  - 跳句/跳章（用户点句、通知栏切章）：onSeek(目标句首)；
 *  - 切走/停止：onLeave（已读进章尾区的那一章补记，同音频）。
 *
 * 朗读源没有曲目：装载时 trackId 为空，只会出章事件（chapter=true、trackId 空），
 * 正是 DESIGN §3.5 定的「朗读源自动记遍走 PassCounter 章分支」的形状。
 * 本类只回答「要不要记」并交出事件；落账（PassCounter）是第 5 步的事。
 *
 * 末句门在句坐标下的含义：朗读以句为粒度，续读/点句/跳章都从句首读起，
 * 落在末句也是从末句句首读完整句——所以「从末句起读」读完即算一遍（读了完整的末句），
 * 而「落点在末句句身之内」这种只有毫秒坐标才有的情形，朗读源不会产生。
 */
public final class ReadAloudPassFeed {

    private final PassMonitor monitor = new PassMonitor();
    private SentenceCoord coord;
    private String bookId = "";

    public ReadAloudPassFeed() {}

    public void setSession(String sessionId) { monitor.setSession(sessionId); }

    /** 装上一本书（导入文档整本即一个 Book，globalOffset 为 0） */
    public void load(String bookId, SentenceCoord coord) {
        this.bookId = bookId == null ? "" : bookId;
        this.coord = coord;
        monitor.loadTrack("", this.bookId, 0, coord.starts(), coord.ends(), coord.lastStarts());
    }

    public boolean loaded() { return coord != null; }

    public String bookId() { return bookId; }

    /** 一句开始读或读到 frac 处；playing=false（暂停中）只记位置不判定 */
    public List<PassMonitor.Event> onProgress(int flat, double frac, boolean playing) {
        if (coord == null) return none();
        return monitor.onSample(coord.pos(flat, frac), playing);
    }

    /** 一句读完，去向 next（-1＝书末读完） */
    public List<PassMonitor.Event> onSentenceDone(int flat, int next) {
        if (coord == null) return none();
        if (next < 0) return monitor.onTrackEnded();
        if (next == flat + 1) {
            return monitor.onSample(coord.pos(next, 0), true);
        }
        if (next <= flat) {
            // 循环回绕：本章读完（自然到章尾）先出事件，再明确开一遍新的
            int ch = coord.chapterOf(flat);
            List<PassMonitor.Event> out = new ArrayList<>(
                    monitor.onSample(coord.ends()[ch], true));
            monitor.rewindTo(coord.chapterOf(next), coord.pos(next, 0));
            return out;
        }
        // 往前跳过几句（不应发生在顺读里，按跳转处理，不记）
        monitor.onSeek(coord.pos(next, 0));
        return none();
    }

    /** 用户跳到某句（点句、跳章）：落在章身才武装；不记 */
    public void onJump(int flat) {
        if (coord == null) return;
        monitor.onSeek(coord.pos(flat, 0));
    }

    /** 切走或停止：已读进章尾区的那一章补记 */
    public List<PassMonitor.Event> onLeave() {
        if (coord == null) return none();
        return monitor.onLeave();
    }

    /** 诊断/测试用 */
    public PassMonitor monitor() { return monitor; }

    private static List<PassMonitor.Event> none() { return new ArrayList<>(); }
}

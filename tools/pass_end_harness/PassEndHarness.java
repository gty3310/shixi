import com.ti.songdu.PassMonitor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * v1.40.0 末句门桌面 harness：直驱 PassMonitor（带每章末句起点的新口径）。
 *
 * 用户口径：从一章中间开始播、只要实际播放经过并播完本章最后一句，这一章
 * 就记一遍；章末回拖重播末句不得重复记；把进度条拖到末句（落进末句句身）
 * 不算，必须实际播放经过末句（从末句起点或其之前进入、顺播越过章尾）。
 *
 * 场景形状：论语式单章轨 251s、末句 6s（末句起点 245000，旧尾线 249000——
 * 末句比旧尾线长，正是旧口径出问题的地方）；大学式三章轨每章 60s、
 * 末句起点分别为 55000/114000/174000。
 *
 * 运行：javac --release 8 -encoding UTF-8 -d /tmp/pass-end-harness \
 *   -sourcepath app/src/main/java tools/pass_end_harness/PassEndHarness.java \
 *   && java -cp /tmp/pass-end-harness PassEndHarness
 */
public class PassEndHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    /** 模拟唯一记账入口的去重：同一键只算一次（与 PassHarness 同）。 */
    static final class Ledger {
        final Set<String> keys = new HashSet<>();
        int chapters;
        int tracks;
        final List<Integer> chapterIdx = new ArrayList<>();

        int apply(List<PassMonitor.Event> ev) {
            if (ev == null) return 0;
            int n = 0;
            for (PassMonitor.Event e : ev) {
                if (e == null || e.dedupKey == null || e.dedupKey.length() == 0) continue;
                if (!keys.add(e.dedupKey)) continue;
                n++;
                if (e.chapter) { chapters++; chapterIdx.add(e.chapterIndex); }
                else tracks++;
            }
            return n;
        }
    }

    static final long END = 251000;
    static final long LS = 245000; // 末句起点（末句长 6s）

    static PassMonitor lunyu() {
        PassMonitor m = new PassMonitor();
        m.setSession("sess-1");
        m.loadTrack("preset-lunyu-5", "lunyu", 4,
                new long[]{0}, new long[]{END}, new long[]{LS});
        return m;
    }

    static void play(PassMonitor m, Ledger led, long from, long to, long step) {
        for (long p = from; p <= to; p += step) led.apply(m.onSample(p, true));
    }

    public static void main(String[] args) {
        // ---------- 1. 从章中途起播，播完末句到章尾：记一遍 ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(125000);
            play(m, led, 125250, END, 250);
            led.apply(m.onTrackEnded());
            check("mid-chapter start, play to the end: one chapter, one track",
                    led.chapters == 1 && led.tracks == 1);
        }

        // ---------- 2. 末句念注尾巴：注中不记，注播完才记 ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(125000);
            play(m, led, 125250, 250750, 250);
            // 末句正文播完、念注中：主轨停在末句尾，采样为暂停态
            led.apply(m.onSample(250900, false));
            led.apply(m.onSample(250900, false));
            check("note at the last sentence: not counted while the note plays",
                    led.chapters == 0 && led.tracks == 0);
            // 注毕恢复，越过章尾并到轨尾
            led.apply(m.onSample(END, true));
            led.apply(m.onTrackEnded());
            check("note at the last sentence: counted after the note finishes",
                    led.chapters == 1 && led.tracks == 1);
        }

        // ---------- 3. 已记一遍后回拖到末句句身重播末句：不得再记（G1） ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            play(m, led, 0, END, 250);
            led.apply(m.onTrackEnded());
            check("first full listen counts", led.chapters == 1 && led.tracks == 1);
            m.onSeek(248000); // 末句句身（末句起点 245000 之后、旧尾线 249000 之前）
            play(m, led, 248250, END, 250);
            led.apply(m.onTrackEnded());
            check("drag back into the last sentence and replay it: no second count",
                    led.chapters == 1 && led.tracks == 1);
        }

        // ---------- 4. 已记一遍后回拖到末句起点之前、整句重听：是新的一遍 ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            play(m, led, 0, END, 250);
            led.apply(m.onTrackEnded());
            m.onSeek(240000); // 末句起点之前
            play(m, led, 240250, END, 250);
            led.apply(m.onTrackEnded());
            check("drag back before the last sentence and hear it whole: a new pass",
                    led.chapters == 2 && led.tracks == 2);
        }

        // ---------- 5. 从末句句身中段起播（只听末句后半段）：不记章（G2） ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(248000);
            play(m, led, 248250, END, 250);
            led.apply(m.onTrackEnded());
            check("start inside the last sentence: chapter not counted, track counted",
                    led.chapters == 0 && led.tracks == 1);
        }

        // ---------- 6. 从末句句首起播（落在末句起点上）：记 ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(LS);
            // 采样栅格从起点之后开始（250ms 一拍），靠入口认定经过
            play(m, led, LS + 250, END, 250);
            led.apply(m.onTrackEnded());
            check("start exactly at the last sentence start: counted",
                    led.chapters == 1 && led.tracks == 1);
        }

        // ---------- 7. 直接拖到结尾残段：不记章 ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(END - 500);
            play(m, led, END - 250, END, 250);
            led.apply(m.onTrackEnded());
            check("seek to the final sliver: chapter not counted, track counted",
                    led.chapters == 0 && led.tracks == 1);
        }

        // ---------- 8. 无末句数据（旧签名装载）：回落旧口径 ----------
        {
            PassMonitor m = new PassMonitor();
            m.setSession("sess-1");
            m.loadTrack("preset-lunyu-5", "lunyu", 4, new long[]{0}, new long[]{END});
            Ledger led = new Ledger();
            m.onSeek(125000);
            play(m, led, 125250, END, 250);
            led.apply(m.onTrackEnded());
            check("no last-sentence data: mid start still counts (legacy)",
                    led.chapters == 1 && led.tracks == 1);
        }
        {
            PassMonitor m = new PassMonitor();
            m.setSession("sess-1");
            m.loadTrack("preset-lunyu-5", "lunyu", 4, new long[]{0}, new long[]{END});
            Ledger led = new Ledger();
            m.onSeek(END - 1);
            play(m, led, END, END, 250);
            led.apply(m.onTrackEnded());
            check("no last-sentence data: seek to end, chapter not counted (legacy)",
                    led.chapters == 0 && led.tracks == 1);
        }

        // ---------- 9. 快照补记带新门：死在章尾区且播过末句 → due；没播过末句 → 不 due ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(125000);
            play(m, led, 125250, 250750, 250);
            m.stampDate("2026-12-04");
            PassMonitor.Snapshot s = m.snapshot();
            check("killed in tail after the last sentence: snapshot due",
                    s.chapterDue() && s.lsKnown && s.lsPlayed);
            led.apply(PassMonitor.eventsDue(s));
            check("killed in tail after the last sentence: settling counts once",
                    led.chapters == 1 && led.tracks == 1);
        }
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(248000); // 末句句身起播
            play(m, led, 248250, 250750, 250);
            PassMonitor.Snapshot s = m.snapshot();
            check("killed in tail without the last sentence: chapter not due",
                    !s.chapterDue());
            led.apply(PassMonitor.eventsDue(s));
            // 末句门只管章事件：曲目一遍按旧口径仍补（拖到结尾同理，见 PassHarness）
            check("killed in tail without the last sentence: chapter skipped, track settles",
                    led.chapters == 0 && led.tracks == 1);
        }

        // ---------- 10. 旧快照（无 ls 字段语义）：按旧口径仍可补记，升级不丢账 ----------
        {
            PassMonitor.Snapshot s = new PassMonitor.Snapshot();
            s.sessionId = "sess-0";
            s.trackId = "preset-lunyu-5";
            s.bookId = "lunyu";
            s.chapter = 4;
            s.armed = true;
            s.tail = true;
            s.single = true;
            s.chapterKey = "auto|sess-0|lunyu|4|a1";
            s.trackKey = "auto|sess-0|preset-lunyu-5|p1";
            // lsKnown/lsPlayed 保持缺省 false（旧版 pass_session.json 没有这两项）
            Ledger led = new Ledger();
            led.apply(PassMonitor.eventsDue(s));
            check("legacy snapshot without ls fields: still settles (upgrade-safe)",
                    led.chapters == 1 && led.tracks == 1);
        }

        // ---------- 11. 多章轨：从第 2 章中途起播，跨章连播到轨尾 ----------
        {
            PassMonitor m = new PassMonitor();
            m.setSession("sess-1");
            m.loadTrack("preset-daxue-full", "daxue", 0,
                    new long[]{0, 60000, 120000},
                    new long[]{60000, 120000, 180000},
                    new long[]{55000, 114000, 174000});
            Ledger led = new Ledger();
            m.onSeek(90000); // 第 2 章中途
            play(m, led, 90250, 180000, 250);
            led.apply(m.onTrackEnded());
            check("multi-chapter: mid start counts ch2 and ch3, one track",
                    led.chapters == 2 && led.tracks == 1
                            && led.chapterIdx.get(0) == 1 && led.chapterIdx.get(1) == 2);
        }

        // ---------- 12. 末章中途起播，采样没越过轨尾、靠播完回调补记（末句门下） ----------
        {
            PassMonitor m = new PassMonitor();
            m.setSession("sess-1");
            m.loadTrack("preset-daxue-full", "daxue", 0,
                    new long[]{0, 60000, 120000},
                    new long[]{60000, 120000, 180000},
                    new long[]{55000, 114000, 174000});
            Ledger led = new Ledger();
            m.onSeek(150000); // 末章中途
            play(m, led, 150250, 179750, 250); // 采样停在轨尾之前
            led.apply(m.onTrackEnded());
            check("last chapter mid start, samples short of the end: counted at track end",
                    led.chapters == 1 && led.tracks == 1 && led.chapterIdx.get(0) == 2);
        }

        // ---------- 13. 中途起播、没播完末句就切走（停在末句之前）：不记 ----------
        {
            PassMonitor m = lunyu();
            Ledger led = new Ledger();
            m.onSeek(125000);
            play(m, led, 125250, 244000, 250); // 停在末句起点之前
            led.apply(m.onLeave());
            check("mid start, leave before the last sentence: no count",
                    led.chapters == 0 && led.tracks == 0);
        }

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

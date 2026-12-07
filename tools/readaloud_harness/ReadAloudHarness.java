import com.ti.songdu.LoopMode;
import com.ti.songdu.PassMonitor;
import com.ti.songdu.ReadAloudCursor;
import com.ti.songdu.ReadAloudPassFeed;
import com.ti.songdu.SentenceCoord;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 导入阅读器第 4 步验收 harness（DESIGN §4 第 4 步硬性要求）：
 * 朗读源以句坐标喂 PassMonitor（真 PassMonitor、经 ReadAloudPassFeed），覆盖
 * 「从章首起播、从章中起播、从末句起播」三种情形，各自的记遍判定与既定口径
 * （v1.40.0 末句门：播完本章最后一句才算一遍，与从哪一句开始无关）一致；
 * 重复触发只记一次（幂等）。另验暂停不记、单章循环每遍新键、切走补记口径、
 * 跳句、读完书末、句坐标与下一句去向。
 *
 * 跑法（纯逻辑，无需任何 jar）：
 *   javac -encoding UTF-8 -d /tmp/readaloud_harness -sourcepath app/src/main/java \
 *     tools/readaloud_harness/ReadAloudHarness.java
 *   java -Dstdout.encoding=UTF-8 -cp /tmp/readaloud_harness ReadAloudHarness
 */
public class ReadAloudHarness {

    static int pass = 0, fail = 0;

    static void check(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  ok   " + name); }
        else { fail++; System.out.println("  FAIL " + name); }
    }

    /** 三章：5 句、4 句、3 句（共 12 句；章首 0/5/9，末句 4/8/11） */
    static SentenceCoord coord() { return new SentenceCoord(new int[]{5, 4, 3}); }

    static ReadAloudPassFeed feed(SentenceCoord c) {
        ReadAloudPassFeed f = new ReadAloudPassFeed();
        f.load("ud_test", c);
        return f;
    }

    /** 模拟朗读源从 start 起读 maxSentences 句（或读到停）：每句报句首、句中、句尾进度，再报读完与去向 */
    static List<PassMonitor.Event> read(ReadAloudPassFeed f, SentenceCoord c, int start,
                                        int maxSentences, LoopMode mode) {
        List<PassMonitor.Event> out = new ArrayList<>();
        int flat = start;
        for (int k = 0; k < maxSentences && flat >= 0; k++) {
            out.addAll(f.onProgress(flat, 0.0, true));
            out.addAll(f.onProgress(flat, 0.5, true));
            out.addAll(f.onProgress(flat, 0.95, true));
            int next = ReadAloudCursor.next(c, flat, mode);
            out.addAll(f.onSentenceDone(flat, next));
            flat = next;
        }
        return out;
    }

    static List<Integer> chapters(List<PassMonitor.Event> evs) {
        List<Integer> l = new ArrayList<>();
        for (PassMonitor.Event e : evs) l.add(e.chapterIndex);
        return l;
    }

    public static void main(String[] args) {
        coordAndCursor();
        threeStarts();
        idempotence();
        pauseAndLeave();
        loops();
        jumps();
        System.out.println("ReadAloudHarness: " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }

    static void coordAndCursor() {
        System.out.println("[句坐标与去向]");
        SentenceCoord c = new SentenceCoord(new int[]{2, 0, 3});
        check("总句数与章数", c.total() == 5 && c.chapterCount() == 3);
        long[] s = c.starts(), e = c.ends(), ls = c.lastStarts();
        check("章界＝句数累计×UNIT", s[0] == 0 && e[0] == 2 * SentenceCoord.UNIT
                && s[2] == 2 * SentenceCoord.UNIT && e[2] == 5 * SentenceCoord.UNIT);
        check("空章零宽、无末句", s[1] == e[1] && ls[1] == -1);
        check("末句起点＝第 n−1 句句首", ls[0] == SentenceCoord.UNIT && ls[2] == 4 * SentenceCoord.UNIT);
        check("UNIT 大于章尾区上限：章尾区总在末句之内",
                SentenceCoord.UNIT > PassMonitor.thresholdFor(0, 100 * SentenceCoord.UNIT));
        check("句内进度钳在本句之内", c.pos(3, 1.5) < 4 * SentenceCoord.UNIT && c.pos(3, -1) == 3 * SentenceCoord.UNIT);
        check("chapterOf 越过空章", c.chapterOf(1) == 0 && c.chapterOf(2) == 2);
        check("顺读越过空章", ReadAloudCursor.next(c, 1, LoopMode.OFF) == 2);
        check("书末循环关即停", ReadAloudCursor.next(c, 4, LoopMode.OFF) == -1);
        check("书末整书循环回首句", ReadAloudCursor.next(c, 4, LoopMode.BOOK) == 0);
        check("章末单章循环回本章首句", ReadAloudCursor.next(c, 4, LoopMode.CHAPTER) == 2
                && ReadAloudCursor.next(c, 1, LoopMode.CHAPTER) == 0);
        check("预合成沿去向、跨循环回绕", ReadAloudCursor.prefetch(c, 3, LoopMode.BOOK, 2).toString().equals("[4, 0]"));
        check("预合成书末停止不越界", ReadAloudCursor.prefetch(c, 4, LoopMode.OFF, 2).isEmpty());
        check("单句单章循环不预合成自己", ReadAloudCursor.prefetch(new SentenceCoord(new int[]{1}), 0, LoopMode.CHAPTER, 2).isEmpty());
        check("下一章跳过空章", ReadAloudCursor.jumpChapter(c, 0, 1) == 2);
        check("末章再下一章没有", ReadAloudCursor.jumpChapter(c, 3, 1) == -1);
        check("上一章：章中先回本章首句", ReadAloudCursor.jumpChapter(c, 3, -1) == 2);
        check("上一章：已在章首到上一非空章", ReadAloudCursor.jumpChapter(c, 2, -1) == 0);
    }

    static void threeStarts() {
        System.out.println("[三种起点 × 末句门]");
        SentenceCoord c = coord();
        // ① 从章首起播：读到书末，三章各一遍
        ReadAloudPassFeed f = feed(c);
        List<PassMonitor.Event> ev = read(f, c, 0, 100, LoopMode.OFF);
        check("章首起播读完全书：三章各记一遍", chapters(ev).toString().equals("[0, 1, 2]"));
        boolean shape = true;
        for (PassMonitor.Event e : ev) shape &= e.chapter && e.trackId.isEmpty() && "ud_test".equals(e.bookId);
        check("事件形状：章事件、无曲目、书为 ud_", shape);

        // ② 从章中起播：第 0 章从第 2 句起，读过末句即记（与从哪一句开始无关）
        f = feed(c);
        ev = read(f, c, 2, 3, LoopMode.OFF); // 读 2、3、4，读完 4 去 5
        check("章中起播读过末句：本章记一遍", chapters(ev).toString().equals("[0]"));

        // ③ 从末句起播（续读/点句落在末句：朗读从末句句首读完整句）
        f = feed(c);
        ev = read(f, c, 4, 1, LoopMode.OFF);
        check("末句起播读完整句：本章记一遍", chapters(ev).toString().equals("[0]"));
        f = feed(c);
        ev = read(f, c, 8, 1, LoopMode.OFF);
        check("第二章末句起播同样记", chapters(ev).toString().equals("[1]"));

        // ③' 反证末句门仍在：若入口落在末句句身中段（毫秒源才有的情形），不记
        f = feed(c);
        List<PassMonitor.Event> neg = new ArrayList<>(f.onProgress(4, 0.5, true));
        neg.addAll(f.onProgress(4, 0.95, true));
        neg.addAll(f.onSentenceDone(4, 5));
        check("反证：入口在末句句身之内不记（末句门照旧生效）", neg.isEmpty());

        // 末句没读完就停：不记
        f = feed(c);
        ev = new ArrayList<>(read(f, c, 0, 4, LoopMode.OFF)); // 读 0..3，停在 4 之前
        ev.addAll(f.onProgress(4, 0.3, true));
        check("末句读到一半：不记", ev.isEmpty());
    }

    static void idempotence() {
        System.out.println("[幂等：重复触发只记一次]");
        SentenceCoord c = coord();
        ReadAloudPassFeed f = feed(c);
        List<PassMonitor.Event> ev = read(f, c, 0, 5, LoopMode.OFF); // 读完第 0 章、进到 5
        check("第 0 章记一次", chapters(ev).toString().equals("[0]"));
        String key = ev.get(0).dedupKey;
        List<PassMonitor.Event> again = new ArrayList<>();
        again.addAll(f.onSentenceDone(4, 5));      // 读完回调重复送达
        again.addAll(f.onProgress(5, 0.0, true));  // 同一拍重复
        again.addAll(f.onProgress(5, 0.0, true));
        again.addAll(f.onLeave());
        again.addAll(f.onLeave());
        check("重复读完/重复采样/重复切走：不再出事件", again.isEmpty());

        // 书末：读完回调连送两次，最后一章只记一次
        f = feed(c);
        ev = read(f, c, 9, 3, LoopMode.OFF);
        List<PassMonitor.Event> dup = new ArrayList<>(ev);
        dup.addAll(f.onSentenceDone(11, -1));
        dup.addAll(f.onLeave());
        check("书末读完连送两次：最后一章只记一次", chapters(dup).toString().equals("[2]"));

        // 同一遍的键稳定：读进章尾区切走补记与随后的读完是同一遍
        f = feed(c);
        List<PassMonitor.Event> a = new ArrayList<>(read(f, c, 0, 4, LoopMode.OFF));
        a.addAll(f.onProgress(4, 0.0, true));
        a.addAll(f.onProgress(4, 0.9, true)); // 进章尾区
        List<PassMonitor.Event> left = f.onLeave();
        List<PassMonitor.Event> after = f.onSentenceDone(4, 5);
        check("章尾区切走补记一次，随后读完不再记", chapters(left).toString().equals("[0]") && after.isEmpty());
        check("不同遍的键不同", !left.get(0).dedupKey.equals(key));
    }

    static void pauseAndLeave() {
        System.out.println("[暂停与切走]");
        SentenceCoord c = coord();
        ReadAloudPassFeed f = feed(c);
        List<PassMonitor.Event> ev = new ArrayList<>(read(f, c, 0, 4, LoopMode.OFF));
        ev.addAll(f.onProgress(4, 0.0, true));
        ev.addAll(f.onProgress(4, 0.5, false));   // 暂停中的位置
        ev.addAll(f.onProgress(5, 0.0, false));   // 暂停中位置越过章尾（不应发生，也不许记）
        check("暂停中的进度不记", ev.isEmpty());
        ev.addAll(f.onProgress(4, 0.6, true));    // 继续读
        ev.addAll(f.onSentenceDone(4, 5));
        check("继续读完末句：记", chapters(ev).toString().equals("[0]"));

        f = feed(c);
        ev = new ArrayList<>(read(f, c, 0, 2, LoopMode.OFF));
        ev.addAll(f.onLeave());
        check("章中切走：不记", ev.isEmpty());

        f = feed(c);
        ev = new ArrayList<>(read(f, c, 5, 3, LoopMode.OFF));
        ev.addAll(f.onProgress(8, 0.0, true));
        ev.addAll(f.onProgress(8, 0.5, true));    // 末句读到一半，未进章尾区
        ev.addAll(f.onLeave());
        check("末句未进章尾区切走：不记", ev.isEmpty());
    }

    static void loops() {
        System.out.println("[循环]");
        SentenceCoord c = coord();
        ReadAloudPassFeed f = feed(c);
        List<PassMonitor.Event> ev = read(f, c, 5, 8, LoopMode.CHAPTER); // 第 1 章读两遍
        check("单章循环读两遍：记两遍", chapters(ev).toString().equals("[1, 1]"));
        Set<String> keys = new HashSet<>();
        for (PassMonitor.Event e : ev) keys.add(e.dedupKey);
        check("单章循环每遍新键", keys.size() == 2);

        f = feed(c);
        ev = read(f, c, 9, 3 + 5, LoopMode.BOOK); // 读完末章、回绕读完第 0 章
        check("整书循环：末章记、回绕后第 0 章记", chapters(ev).toString().equals("[2, 0]"));

        SentenceCoord one = new SentenceCoord(new int[]{3});
        f = feed(one);
        ev = read(f, one, 0, 6, LoopMode.BOOK);
        check("单章书整书循环：每遍各记", chapters(ev).toString().equals("[0, 0]"));
    }

    static void jumps() {
        System.out.println("[跳句/跳章]");
        SentenceCoord c = coord();
        ReadAloudPassFeed f = feed(c);
        List<PassMonitor.Event> ev = new ArrayList<>(read(f, c, 0, 2, LoopMode.OFF));
        f.onJump(9); // 跳到第 2 章章首
        ev.addAll(read(f, c, 9, 3, LoopMode.OFF));
        check("章中跳到下一章读完：只记跳去的那章", chapters(ev).toString().equals("[2]"));

        f = feed(c);
        ev = new ArrayList<>(read(f, c, 0, 2, LoopMode.OFF));
        f.onJump(4); // 点末句
        ev.addAll(read(f, c, 4, 1, LoopMode.OFF));
        check("点末句从句首读完：记（同音频点末句从句首播）", chapters(ev).toString().equals("[0]"));

        f = feed(c);
        ev = new ArrayList<>(read(f, c, 0, 5, LoopMode.OFF));
        f.onJump(2); // 记过之后跳回本章章身重读
        ev.addAll(read(f, c, 2, 3, LoopMode.OFF));
        check("记过后跳回章身重读：下一遍可再记", chapters(ev).toString().equals("[0, 0]"));
    }
}

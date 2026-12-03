import com.ti.songdu.BookCountFormat;
import com.ti.songdu.ChapterStatLine;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.38.0 单轨分章书主卡（大学/中庸与论语组头同式）桌面 harness：直接驱动 App 的
 * ChapterStatLine＋BookCountFormat 本体（首页组头/书行与篇目页共用的唯一派生口）。
 *
 * 合成两本分章账的逐日数据（自动 a＋手动 m 合并值，跨日/跨周/跨月），「今日」
 * 固定为 2026-12-03（周四；本周一 11-30、上周 11-23..11-29、本月自 12-01、
 * 上月为 11 月整月），断言：
 *  1) 整本今日＝Σ各节今日（整本 Counts 的 on 与逐节直算逐日相等），折算
 *     wholeBookToday(Σ, 节数) 手算对值（大学 Σ6/12→0.5；中庸 Σ24/24→1.0、
 *     Σ30/24→1.3 的 HALF_UP 边界）；
 *  2) 整本八档派生＝逐节派生再求和（窗口皆按日对齐、total 可加，两路必同值）——
 *     即首页书头统计行与「把每节统计加起来」严格一致；
 *  3) 节行派生与篇目页同源：ChapterStatLine 的 today/total 与对原始逐日数据的
 *     直算（ChapterStatsStore.chapterToday/chapterTotal 的定义）逐节相等；
 *     本月进度口径（chapterSumBetween 本月）与 count("month") 派生逐节相等；
 *  4) 勾选只显勾选项：整本行（按 MainActivity 组头/书头的拼法：label＋
 *     wholeBook 折算＋「 遍」）与节行（ChapterStatLine.text）在勾选
 *     {昨日,本周,总计} 时只含此三项、顺序为规范序、数值来自分章账派生。
 *
 * 运行：javac -encoding UTF-8 -d <out> -sourcepath app/src/main/java \
 *       tools/bookcard_harness/BookCardHarness.java && java -cp <out> BookCardHarness
 */
public class BookCardHarness {

    static int passed = 0, failed = 0;

    static void check(String name, int expected, int got) {
        if (expected == got) {
            passed++;
            System.out.println("  PASS " + name + " -> " + got);
        } else {
            failed++;
            System.out.println("  FAIL " + name + " (expected " + expected + ", got " + got + ")");
        }
    }

    static void checkStr(String name, String expected, String got) {
        if (expected.equals(got)) {
            passed++;
            System.out.println("  PASS " + name + " -> " + got);
        } else {
            failed++;
            System.out.println("  FAIL " + name + " (expected [" + expected + "], got [" + got + "])");
        }
    }

    static void checkTrue(String name, boolean cond, String detail) {
        if (cond) {
            passed++;
            System.out.println("  PASS " + name + " -> " + detail);
        } else {
            failed++;
            System.out.println("  FAIL " + name + " (" + detail + ")");
        }
    }

    /** 合成账：key = 章序*10000 + epochDay，value = 当日 a+m 合并遍数 */
    static final class FakeBook {
        final int nCh;
        final Map<Long, Integer> cell = new HashMap<>();
        FakeBook(int nCh) { this.nCh = nCh; }
        void put(int ch, LocalDate d, int v) { cell.put(ch * 100000L + d.toEpochDay(), v); }
        int on(int ch, LocalDate d) { return cell.getOrDefault(ch * 100000L + d.toEpochDay(), 0); }
        int total(int ch) {
            int s = 0;
            for (Map.Entry<Long, Integer> e : cell.entrySet()) {
                if (e.getKey() / 100000L == ch) s += e.getValue();
            }
            return s;
        }
        ChapterStatLine.Counts chapterCounts(final int ch) {
            return new ChapterStatLine.Counts() {
                @Override public int on(LocalDate d) { return FakeBook.this.on(ch, d); }
                @Override public int total() { return FakeBook.this.total(ch); }
            };
        }
        ChapterStatLine.Counts bookCounts() {
            return new ChapterStatLine.Counts() {
                @Override public int on(LocalDate d) {
                    int s = 0;
                    for (int c = 0; c < nCh; c++) s += FakeBook.this.on(c, d);
                    return s;
                }
                @Override public int total() {
                    int s = 0;
                    for (int c = 0; c < nCh; c++) s += FakeBook.this.total(c);
                    return s;
                }
            };
        }
    }

    static final LocalDate TODAY = LocalDate.of(2026, 12, 3); // 周四
    static final String[] KEYS = {"today", "yesterday", "daybefore", "week",
            "lastweek", "month", "lastmonth", "total"};

    public static void main(String[] args) {
        // ---------- 大学（12 节）合成账 ----------
        FakeBook dx = new FakeBook(12);
        dx.put(0, TODAY, 2);
        dx.put(0, LocalDate.of(2026, 12, 2), 1);   // 昨日
        dx.put(0, LocalDate.of(2026, 11, 30), 3);  // 本周一（同时属上月）
        dx.put(0, LocalDate.of(2026, 11, 25), 2);  // 上周
        dx.put(0, LocalDate.of(2026, 11, 5), 4);   // 上月
        dx.put(1, TODAY, 1);
        dx.put(1, LocalDate.of(2026, 12, 1), 2);   // 本月 1 日
        dx.put(1, LocalDate.of(2026, 11, 29), 1);  // 上周日（同时属上月）
        dx.put(2, TODAY, 3);
        dx.put(5, LocalDate.of(2026, 10, 15), 5);  // 远期：只进 total

        System.out.println("[1] 整本今日＝Σ各节今日＋wholeBook 折算");
        int sumTodayDx = 0;
        for (int c = 0; c < 12; c++) sumTodayDx += dx.on(c, TODAY);
        check("大学 Σ各节今日（直算）", 6, sumTodayDx);
        check("大学 整本 Counts.on(今日)", 6, dx.bookCounts().on(TODAY));
        checkStr("大学 wholeBookToday(6,12)", "0.5", BookCountFormat.wholeBookToday(6, 12));
        // 整本逐日与逐节直算逐日相等（抽查一周）
        boolean dailyOk = true;
        for (LocalDate d = TODAY.minusDays(40); !d.isAfter(TODAY); d = d.plusDays(1)) {
            int s = 0;
            for (int c = 0; c < 12; c++) s += dx.on(c, d);
            if (dx.bookCounts().on(d) != s) dailyOk = false;
        }
        checkTrue("大学 整本逐日＝逐节直算（41 天）", dailyOk, "逐日一致");

        System.out.println("[2] 整本八档派生＝逐节派生再求和");
        for (String k : KEYS) {
            int viaBook = ChapterStatLine.count(k, dx.bookCounts(), TODAY);
            int viaChapters = 0;
            for (int c = 0; c < 12; c++) {
                viaChapters += ChapterStatLine.count(k, dx.chapterCounts(c), TODAY);
            }
            check("大学 整本派生 " + k, viaChapters, viaBook);
        }
        // 手算抽查：本周＝周一3＋12-01 2＋昨日1＋今日6＝12；上月＝周一3＋11-25 2＋11-05 4＋11-29 1＝10
        check("大学 本周手算", 12, ChapterStatLine.count("week", dx.bookCounts(), TODAY));
        check("大学 上月手算", 10, ChapterStatLine.count("lastmonth", dx.bookCounts(), TODAY));
        check("大学 总计手算", 24, ChapterStatLine.count("total", dx.bookCounts(), TODAY));

        System.out.println("[3] 节行派生与篇目页同源（直算对值）＋本月进度口径");
        LocalDate monthFirst = TODAY.withDayOfMonth(1);
        for (int c = 0; c < 12; c++) {
            ChapterStatLine.Counts cc = dx.chapterCounts(c);
            check("大学 第" + (c + 1) + "节 today 派生＝直算", dx.on(c, TODAY),
                    ChapterStatLine.count("today", cc, TODAY));
            check("大学 第" + (c + 1) + "节 total 派生＝直算", dx.total(c),
                    ChapterStatLine.count("total", cc, TODAY));
            int monthDirect = 0;
            for (LocalDate d = monthFirst; !d.isAfter(TODAY); d = d.plusDays(1)) monthDirect += dx.on(c, d);
            check("大学 第" + (c + 1) + "节 month 派生＝chapterSumBetween 口径", monthDirect,
                    ChapterStatLine.count("month", cc, TODAY));
        }
        int monthPian = 0;
        for (int c = 0; c < 12; c++) {
            if (ChapterStatLine.count("month", dx.chapterCounts(c), TODAY) > 0) monthPian++;
        }
        check("大学 本月进度（有遍数的节数）", 3, monthPian);

        System.out.println("[4] 勾选只显勾选项（整本行＋节行）");
        List<String> sel = Arrays.asList("yesterday", "week", "total");
        // 整本行：逐字复刻 MainActivity 组头/书头的拼法
        StringBuilder bsb = new StringBuilder();
        for (String k : sel) {
            if (bsb.length() > 0) bsb.append(" · ");
            bsb.append(ChapterStatLine.label(k)).append(' ')
                    .append(BookCountFormat.wholeBook(
                            ChapterStatLine.count(k, dx.bookCounts(), TODAY), 12))
                    .append(" 遍");
        }
        // 昨日整本＝1→1/12→0.1；本周＝12→1.0；总计＝24→2.0（HALF_UP 一位小数）
        checkStr("大学 整本行（勾选三项）", "昨日 0.1 遍 · 本周 1.0 遍 · 总计 2.0 遍", bsb.toString());
        String chLine = ChapterStatLine.text(sel, dx.chapterCounts(0), TODAY);
        checkStr("大学 第1节 节行（勾选三项）", "昨日 1 遍 · 本周 6 遍 · 总计 12 遍", chLine);
        checkTrue("整本行不含未勾选项", !bsb.toString().contains("今日") && !bsb.toString().contains("本月"),
                bsb.toString());
        checkTrue("节行不含未勾选项", !chLine.contains("今日") && !chLine.contains("本月"), chLine);

        // ---------- 中庸（24 节）合成账 ----------
        System.out.println("[5] 中庸（24 节）整本折算");
        FakeBook zy = new FakeBook(24);
        for (int c = 0; c < 24; c++) zy.put(c, TODAY, 1);
        checkStr("中庸 Σ24/24 wholeBookToday", "1.0",
                BookCountFormat.wholeBookToday(zy.bookCounts().on(TODAY), 24));
        for (int c = 0; c < 6; c++) zy.put(c, TODAY, 2); // 前 6 节各再 +1 → Σ30
        check("中庸 Σ各节今日", 30, zy.bookCounts().on(TODAY));
        checkStr("中庸 Σ30/24 HALF_UP 边界", "1.3",
                BookCountFormat.wholeBookToday(zy.bookCounts().on(TODAY), 24));
        checkStr("整本 0 遍兜底", "0.0", BookCountFormat.wholeBook(0, 24));

        System.out.println();
        System.out.println("BookCardHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

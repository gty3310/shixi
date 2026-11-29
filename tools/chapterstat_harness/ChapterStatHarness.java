import com.ti.songdu.ChapterStatLine;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.37.1 首页篇行统计派生桌面 harness：直接驱动 App 的 ChapterStatLine 本体。
 *
 * 合成一本分章账的逐日数据（自动 a＋手动 m 两路，跨日/跨周/跨月/跨季），
 * 「今日」固定为 2026-11-29（周日；本周一 11-23、上周 11-16..11-22、本月自
 * 11-01、上月为 10 月整月），断言：
 *  1) 八个时段键的派生值与手算一致；
 *  2) 手动把今日 +4（等价 PassCounter.manualAdjustChapterToday 的落账效果：
 *     今日 m 路 +4）后，今日/本周/本月/总计同增 4，昨日/前日/上周/上月不变
 *     ——即用户实报「今日点到 5、总计纹丝不动」的反面；
 *  3) 同源同值：派生的 today/total 与对原始逐日数据的直算（ChapterStatsStore
 *     的 chapterToday/chapterTotal 定义、篇目页篇行「今日/已读」所读的同一对
 *     原语）逐一相等；
 *  4) 周界：today 取周一时，本周只含当日、上周含上周整周；
 *  5) 勾选拼串（v1.37.1 追加项）：给定勾选集合（如仅昨日/本周/总计），
 *     ChapterStatLine.text 只含勾选项、顺序即键序、数值来自分章账派生；
 *     整本 Counts 适配（组头/篇目页整本行用法）的窗口派生与逐篇同源。
 *
 * 运行：javac -encoding UTF-8 -d <out> -sourcepath app/src/main/java \
 *       tools/chapterstat_harness/ChapterStatHarness.java && java -cp <out> ChapterStatHarness
 */
public class ChapterStatHarness {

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

    /** 合成账：key=日期，value={a, m}；on()=a+m，total()=Σ(a+m)，与 ChapterStatsStore 定义同构 */
    static final class FakeCounts implements ChapterStatLine.Counts {
        final Map<LocalDate, int[]> days = new HashMap<>();

        void put(String iso, int a, int m) {
            days.put(LocalDate.parse(iso), new int[]{a, m});
        }

        @Override public int on(LocalDate day) {
            int[] e = days.get(day);
            return e == null ? 0 : e[0] + e[1];
        }

        @Override public int total() {
            int s = 0;
            for (int[] e : days.values()) s += e[0] + e[1];
            return s;
        }
    }

    static FakeCounts sampleData() {
        FakeCounts c = new FakeCounts();
        c.put("2026-11-29", 1, 0); // 今日（周日）
        c.put("2026-11-28", 2, 0); // 昨日
        c.put("2026-11-27", 0, 1); // 前日（纯手动）
        c.put("2026-11-24", 1, 0); // 本周内（周二）
        c.put("2026-11-18", 3, 1); // 上周内（周三）
        c.put("2026-11-05", 2, 0); // 本月内、本周外
        c.put("2026-10-15", 2, 2); // 上月内
        c.put("2026-09-10", 5, 0); // 更早（只入总计）
        return c;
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

    public static void main(String[] args) {
        LocalDate today = LocalDate.of(2026, 11, 29); // 周日
        FakeCounts c = sampleData();

        System.out.println("[1] 八档派生（手算对值）");
        check("today", 1, ChapterStatLine.count("today", c, today));
        check("yesterday", 2, ChapterStatLine.count("yesterday", c, today));
        check("daybefore", 1, ChapterStatLine.count("daybefore", c, today));
        check("week", 5, ChapterStatLine.count("week", c, today));
        check("lastweek", 4, ChapterStatLine.count("lastweek", c, today));
        check("month", 11, ChapterStatLine.count("month", c, today));
        check("lastmonth", 4, ChapterStatLine.count("lastmonth", c, today));
        check("total", 20, ChapterStatLine.count("total", c, today));
        check("unknown-key-fallback=today", 1, ChapterStatLine.count("bogus", c, today));

        System.out.println("[2] counts() 与键序对齐");
        List<String> keys = Arrays.asList("today", "yesterday", "week", "lastweek", "month", "total");
        int[] vals = ChapterStatLine.counts(keys, c, today);
        int[] expect = {1, 2, 5, 4, 11, 20};
        for (int i = 0; i < keys.size(); i++) check("counts[" + keys.get(i) + "]", expect[i], vals[i]);

        System.out.println("[3] 手动今日 +4 后随动（本周/本月/总计同增，其余不变）");
        int[] e = c.days.get(today);
        e[1] += 4; // manualAdjustChapterToday 的落账效果：今日 m 路 +4
        check("today+4", 5, ChapterStatLine.count("today", c, today));
        check("week+4", 9, ChapterStatLine.count("week", c, today));
        check("month+4", 15, ChapterStatLine.count("month", c, today));
        check("total+4", 24, ChapterStatLine.count("total", c, today));
        check("yesterday不变", 2, ChapterStatLine.count("yesterday", c, today));
        check("daybefore不变", 1, ChapterStatLine.count("daybefore", c, today));
        check("lastweek不变", 4, ChapterStatLine.count("lastweek", c, today));
        check("lastmonth不变", 4, ChapterStatLine.count("lastmonth", c, today));

        System.out.println("[4] 同源同值（与逐日直算＝篇目页 chapterToday/chapterTotal 口径）");
        int bruteToday = 0, bruteTotal = 0;
        for (Map.Entry<LocalDate, int[]> en : c.days.entrySet()) {
            int v = en.getValue()[0] + en.getValue()[1];
            bruteTotal += v;
            if (en.getKey().equals(today)) bruteToday = v;
        }
        check("today==直算", bruteToday, ChapterStatLine.count("today", c, today));
        check("total==直算", bruteTotal, ChapterStatLine.count("total", c, today));

        System.out.println("[5] 周界（today=周一 2026-11-23）");
        LocalDate monday = LocalDate.of(2026, 11, 23);
        check("周一时week只含本周", 0, ChapterStatLine.count("week", c, monday));
        check("周一时lastweek含11-18", 4, ChapterStatLine.count("lastweek", c, monday));

        System.out.println("[6] 勾选拼串（v1.37.1 追加：只显勾选项、数值来自分章账派生）");
        FakeCounts c2 = sampleData(); // 未被 [3] 的 +4 污染的另一份
        String picked = ChapterStatLine.text(Arrays.asList("yesterday", "week", "total"), c2, today);
        checkStr("仅勾昨日/本周/总计", "昨日 2 遍 · 本周 5 遍 · 总计 20 遍", picked);
        check("未勾今日不入行", 0, picked.contains("今日") ? 1 : 0);
        check("未勾本月不入行", 0, picked.contains("本月") ? 1 : 0);
        checkStr("仅勾今日", "今日 1 遍",
                ChapterStatLine.text(Arrays.asList("today"), c2, today));
        checkStr("全勾八档规范序",
                "今日 1 遍 · 昨日 2 遍 · 前日 1 遍 · 本周 5 遍 · 上周 4 遍 · 本月 11 遍 · 上月 4 遍 · 总计 20 遍",
                ChapterStatLine.text(Arrays.asList("today", "yesterday", "daybefore", "week",
                        "lastweek", "month", "lastmonth", "total"), c2, today));

        System.out.println("[7] 整本适配（组头/篇目页整本行：逐日=全书合计、总计=全书累计）");
        FakeCounts chB = new FakeCounts();
        chB.put("2026-11-29", 1, 1); // 今日 2
        chB.put("2026-11-20", 0, 2); // 上周五 2
        ChapterStatLine.Counts book = new ChapterStatLine.Counts() {
            @Override public int on(LocalDate d) { return c2.on(d) + chB.on(d); }
            @Override public int total() { return c2.total() + chB.total(); }
        };
        check("整本today", 3, ChapterStatLine.count("today", book, today));
        check("整本week", 7, ChapterStatLine.count("week", book, today));
        check("整本lastweek", 6, ChapterStatLine.count("lastweek", book, today));
        check("整本total", 24, ChapterStatLine.count("total", book, today));
        checkStr("标签week", "本周", ChapterStatLine.label("week"));
        checkStr("标签null兜底", "今日", ChapterStatLine.label(null));

        System.out.println("ChapterStatHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

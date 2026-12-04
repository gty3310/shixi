import com.ti.songdu.BookDurationLine;
import com.ti.songdu.DurationFmt;

/**
 * v1.41.0 整本总时长桌面 harness：直接驱动 App 的 BookDurationLine＋
 * DurationFmt 本体（首页组头/书头与篇目页整本行共用的唯一聚合＋换算口）。
 *
 * 断言：
 *  1) 多章求和：逐章时长手算对值（含《论语》式 20 篇×6 分钟＝2 小时）；
 *  2) 倍速换算：1.0 原样、2.0 约减半、0.5 加倍；BookDurationLine.text 与
 *     DurationFmt.fmtDurationAt（即 Store.fmtDurationAt 下沉后的同一实现）
 *     对同一组数值逐字一致——全仓只有一套换算口径；
 *  3) 下沉不变性：DurationFmt 的 fmtTime/fmtDuration/scaledMs 对边界值
 *     的输出与下沉前 Store 实现逐字一致（手算值）；
 *  4) 兜底：零/负时长章（缺音频）按 0 计不影响其余章；全缺/空数组/
 *     null → 总和 0、text 返回空串（调用方不显示）。
 *
 * 运行：javac -encoding UTF-8 -d <out> -sourcepath app/src/main/java \
 *       tools/bookduration_harness/BookDurationHarness.java && java -cp <out> BookDurationHarness
 */
public class BookDurationHarness {

    static int passed = 0, failed = 0;

    static void check(String name, long expected, long got) {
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

    public static void main(String[] args) {
        System.out.println("[1] 多章求和");
        check("三章求和", 3_600_000L,
                BookDurationLine.totalMs(new long[]{600_000, 1_200_000, 1_800_000}));
        long[] lunyu = new long[20];
        for (int i = 0; i < lunyu.length; i++) lunyu[i] = 360_000;
        check("论语式20篇求和", 7_200_000L, BookDurationLine.totalMs(lunyu));
        check("单章", 3_600_000L, BookDurationLine.totalMs(new long[]{3_600_000}));

        System.out.println("[2] 倍速换算（经 BookDurationLine.text）");
        checkStr("原速整本", "全书约 1 小时 0 分",
                BookDurationLine.text(new long[]{600_000, 1_200_000, 1_800_000}, 1.0f));
        checkStr("2倍速约减半", "全书约 30 分 0 秒",
                BookDurationLine.text(new long[]{600_000, 1_200_000, 1_800_000}, 2.0f));
        checkStr("0.5倍速加倍", "全书约 2 小时 0 分",
                BookDurationLine.text(new long[]{600_000, 1_200_000, 1_800_000}, 0.5f));
        checkStr("论语2倍速约1小时", "全书约 1 小时 0 分",
                BookDurationLine.text(lunyu, 2.0f));
        checkStr("论语原速约2小时", "全书约 2 小时 0 分",
                BookDurationLine.text(lunyu, 1.0f));

        System.out.println("[3] 与唯一换算实现逐字一致（DurationFmt＝Store 转调目标）");
        long[][] sets = {
                {600_000, 1_200_000, 1_800_000},
                {123_456, 789},
                {360_000, 360_000},
        };
        float[] speeds = {1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 0.75f};
        for (int s = 0; s < sets.length; s++) {
            for (float sp : speeds) {
                long total = BookDurationLine.totalMs(sets[s]);
                checkStr("同源 set" + s + " @" + sp,
                        "全书约 " + DurationFmt.fmtDurationAt(total, sp),
                        BookDurationLine.text(sets[s], sp));
            }
        }

        System.out.println("[4] 下沉不变性（DurationFmt 与旧 Store 实现手算对值）");
        checkStr("fmtDuration 秒级", "59 秒", DurationFmt.fmtDuration(59_000));
        checkStr("fmtDuration 分级", "1 分 0 秒", DurationFmt.fmtDuration(60_000));
        checkStr("fmtDuration 时级", "1 小时 1 分", DurationFmt.fmtDuration(3_660_000));
        checkStr("fmtTime", "61:01", DurationFmt.fmtTime(3_661_000));
        checkStr("fmtTimeAt 2倍速", "60:00", DurationFmt.fmtTimeAt(7_200_000, 2.0f));
        check("scaledMs 1.0原样", 123_456L, DurationFmt.scaledMs(123_456, 1.0f));
        check("scaledMs 速度0兜底", 123_456L, DurationFmt.scaledMs(123_456, 0f));
        check("scaledMs 2倍速整秒", 1_800_000L, DurationFmt.scaledMs(3_600_000, 2.0f));

        System.out.println("[5] 零/缺时长兜底");
        check("混零负求和", 1_200_000L,
                BookDurationLine.totalMs(new long[]{600_000, 0, -5, 600_000}));
        checkStr("混零负文本", "全书约 20 分 0 秒",
                BookDurationLine.text(new long[]{600_000, 0, -5, 600_000}, 1.0f));
        check("全缺求和", 0L, BookDurationLine.totalMs(new long[]{0, 0, -1}));
        checkStr("全缺不显示", "", BookDurationLine.text(new long[]{0, 0}, 1.0f));
        check("空数组求和", 0L, BookDurationLine.totalMs(new long[]{}));
        checkStr("空数组不显示", "", BookDurationLine.text(new long[]{}, 2.0f));
        check("null求和", 0L, BookDurationLine.totalMs(null));
        checkStr("null不显示", "", BookDurationLine.text(null, 1.0f));

        System.out.println("BookDurationHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

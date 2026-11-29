import com.ti.songdu.ChapterTodayEdit;
import com.ti.songdu.LastPosition;
import com.ti.songdu.MarkRange;

/**
 * v1.37.0 新纯逻辑桌面 harness：直接驱动 App 本体（-sourcepath 指向 App 源码），
 * 覆盖三件可纯函数化的新口径——
 *  ① 多句选区吸附展开与点色目标（MarkRange）；
 *  ⑤ 整本步进的逐篇钳制规格（ChapterTodayEdit.stepAll，与 PassCounter
 *     .manualStepWholeBook 逐篇走 adjustChapterToday 的规则同文）；
 *  ④ 上次位置编解码（LastPosition.Data：往返、坏串、边界）。
 * 运行：javac -encoding UTF-8 -d <out> -sourcepath app/src/main/java tools/v1370_harness/V1370Harness.java
 */
public class V1370Harness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    public static void main(String[] args) {
        // ---- MarkRange：吸附展开 ----
        int[] r = MarkRange.normalize(3, 7);
        check("normalize 正序", r[0] == 3 && r[1] == 7);
        r = MarkRange.normalize(7, 3);
        check("normalize 逆序交换", r[0] == 3 && r[1] == 7);
        r = MarkRange.normalize(5, 5);
        check("normalize 同句", r[0] == 5 && r[1] == 5);
        check("isRange 多句", MarkRange.isRange(3, 7));
        check("isRange 单句为假", !MarkRange.isRange(5, 5));
        // ---- MarkRange：点色目标（0=无 1=黄 2=绿 3=蓝，与 NotesStore.MARK_* 同值） ----
        check("锚句无色点黄→黄", MarkRange.targetMark(0, 1) == 1);
        check("锚句黄点绿→覆盖为绿", MarkRange.targetMark(1, 2) == 2);
        check("锚句蓝点蓝→整段清", MarkRange.targetMark(3, 3) == 0);
        check("锚句绿点黄→覆盖为黄", MarkRange.targetMark(2, 1) == 1);

        // ---- stepAll：整本步进规格 ----
        int[] in = {0, 1, 3};
        int[] out = ChapterTodayEdit.stepAll(in, 1);
        check("stepAll +1 逐篇加", out[0] == 1 && out[1] == 2 && out[2] == 4);
        check("stepAll 不改入参", in[0] == 0 && in[1] == 1 && in[2] == 3);
        out = ChapterTodayEdit.stepAll(in, -1);
        check("stepAll -1 下限 0", out[0] == 0 && out[1] == 0 && out[2] == 2);
        out = ChapterTodayEdit.stepAll(new int[]{0, 0}, -1);
        check("stepAll 全 0 再减仍 0", out[0] == 0 && out[1] == 0);
        check("stepAll 空数组", ChapterTodayEdit.stepAll(new int[0], 1).length == 0);
        check("stepAll null→空", ChapterTodayEdit.stepAll(null, 1).length == 0);
        // 整本派生平均口径自洽：Σ(stepAll) 与逐篇独立钳制一致（20 篇、参差）
        int[] book = new int[20];
        for (int i = 0; i < 20; i++) book[i] = i % 3; // 0,1,2,0,1,2...
        int[] stepped = ChapterTodayEdit.stepAll(book, -1);
        boolean floorOk = true;
        for (int v : stepped) if (v < 0) floorOk = false;
        check("stepAll 20 篇 -1 无负数", floorOk && stepped[0] == 0 && stepped[1] == 0 && stepped[2] == 1);

        // ---- LastPosition 编解码 ----
        LastPosition.Data d = new LastPosition.Data();
        d.trackId = "preset-lunyu-05";
        d.bookId = "lunyu";
        d.chapter = 4;
        d.flat = 37;
        d.posMs = 123456L;
        LastPosition.Data back = LastPosition.Data.parse(d.encode());
        check("LastPosition 往返", back != null && back.trackId.equals("preset-lunyu-05")
                && back.bookId.equals("lunyu") && back.chapter == 4 && back.flat == 37
                && back.posMs == 123456L);
        LastPosition.Data empty = new LastPosition.Data();
        empty.trackId = "t1";
        LastPosition.Data eb = LastPosition.Data.parse(empty.encode());
        check("LastPosition 缺省值往返", eb != null && eb.bookId.isEmpty()
                && eb.chapter == -1 && eb.flat == -1 && eb.posMs == 0);
        check("parse null→null", LastPosition.Data.parse(null) == null);
        check("parse 空串→null", LastPosition.Data.parse("") == null);
        check("parse 段数不足→null", LastPosition.Data.parse("a|b|1") == null);
        check("parse 数字坏→null", LastPosition.Data.parse("a|b|x|2|3") == null);
        check("parse 无 trackId→null", LastPosition.Data.parse("|b|1|2|3") == null);
        LastPosition.Data neg = LastPosition.Data.parse("t|b|-1|-1|-50");
        check("parse 负 posMs 钳 0", neg != null && neg.posMs == 0);

        System.out.println("v1370 harness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

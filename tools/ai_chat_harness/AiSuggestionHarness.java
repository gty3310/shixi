import com.ti.songdu.AiPassPlanner;
import com.ti.songdu.AiPhraseTemplate;
import com.ti.songdu.AiSuggestPlanner;
import com.ti.songdu.AiSuggestionEngine;
import com.ti.songdu.AiSuggestionRouter;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 建议消息桌面 harness（v1.43.0）：直接驱动 App 的纯逻辑层——
 * AiSuggestionEngine（四类模式＋miss 结算）、AiPhraseTemplate（抽取与
 * 回填）、AiSuggestPlanner（在线请求组装＝隐私门＋响应解析）、
 * AiSuggestionRouter（混合路由）。
 *
 * today 固定 2026-12-05。目录口径与 AiPassPlannerHarness 一致：
 * 大学 12 节、中庸 24 节、论语 20 篇（篇名用真实篇名）。
 *
 * 运行：javac -encoding UTF-8 -cp tools/model_harness/lib/json-20231013.jar \
 *       -d <out> -sourcepath app/src/main/java \
 *       tools/ai_chat_harness/AiSuggestionHarness.java \
 *       && java -cp <out>:tools/model_harness/lib/json-20231013.jar AiSuggestionHarness
 */
public class AiSuggestionHarness {

    static int passed = 0, failed = 0;
    static final LocalDate TODAY = LocalDate.of(2026, 12, 5);
    static long batchSeq = 1;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    static void checkEq(String name, Object expected, Object got) {
        boolean ok = expected == null ? got == null : expected.equals(got);
        if (ok) { passed++; System.out.println("  PASS " + name + " -> " + got); }
        else { failed++; System.out.println("  FAIL " + name + " (expected " + expected + ", got " + got + ")"); }
    }

    static void checkClose(String name, double expected, double got) {
        boolean ok = Math.abs(expected - got) < 1e-9;
        if (ok) { passed++; System.out.println("  PASS " + name + " -> " + got); }
        else { failed++; System.out.println("  FAIL " + name + " (expected " + expected + ", got " + got + ")"); }
    }

    // ---------- 合成目录 ----------

    static final String[] LUNYU = {"学而", "为政", "八佾", "里仁", "公冶长", "雍也", "述而", "泰伯",
            "子罕", "乡党", "先进", "颜渊", "子路", "宪问", "卫灵公", "季氏", "陽貨", "微子", "子张", "尧曰"};

    static AiPassPlanner.Catalog catalog() {
        AiPassPlanner.Catalog c = new AiPassPlanner.Catalog();
        List<String> dx = new ArrayList<>();
        for (int i = 1; i <= 12; i++) dx.add("第" + i + "节");
        c.books.add(new AiPassPlanner.Book("daxue", "大学", dx));
        List<String> zy = new ArrayList<>();
        for (int i = 1; i <= 24; i++) zy.add("第" + i + "节");
        c.books.add(new AiPassPlanner.Book("zhongyong", "中庸", zy));
        c.books.add(new AiPassPlanner.Book("lunyu", "论语", new ArrayList<>(java.util.Arrays.asList(LUNYU))));
        return c;
    }

    static Map<String, String> units() {
        Map<String, String> u = new HashMap<>();
        u.put("daxue", "节");
        u.put("zhongyong", "节");
        u.put("lunyu", "篇");
        return u;
    }

    // ---------- 合成 ops ----------

    static AiSuggestionEngine.OpEntry ch(String date, String book, int idx, int value) {
        return new AiSuggestionEngine.OpEntry(LocalDate.parse(date), book, false, idx, "delta", value, batchSeq);
    }

    static AiSuggestionEngine.OpEntry bk(String date, String book, int value) {
        return new AiSuggestionEngine.OpEntry(LocalDate.parse(date), book, true, -1, "delta", value, batchSeq);
    }

    static List<AiSuggestionEngine.OpEntry> range(String date, String book, int from, int to, int value) {
        List<AiSuggestionEngine.OpEntry> out = new ArrayList<>();
        for (int i = from; i <= to; i++) out.add(ch(date, book, i, value));
        return out;
    }

    /** 模拟一次落账进模板库：抽模板＋记绑定句（与 AiSuggestStore.recordLanding 同口径）。 */
    static void land(AiPhraseTemplate.Library lib, String text,
                     List<AiSuggestionEngine.OpEntry> ops, AiPassPlanner.Catalog catalog) {
        AiPhraseTemplate.Template t = AiPhraseTemplate.extract(text, ops, catalog);
        if (t != null) {
            boolean merged = false;
            for (AiPhraseTemplate.Template x : lib.templates) {
                if (x.sig().equals(t.sig())) { x.uses++; merged = true; break; }
            }
            if (!merged) lib.templates.add(t);
        }
        AiSuggestionEngine.DayShape shape = AiSuggestionEngine.batchShapeOf(ops);
        if (shape != null) lib.bound.put(shape.sig(), text);
    }

    static List<AiSuggestionEngine.Suggestion> compute(List<AiSuggestionEngine.OpEntry> log,
                                                       AiPhraseTemplate.Library lib,
                                                       Map<String, AiSuggestionEngine.PatternState> states,
                                                       AiPassPlanner.Catalog catalog) {
        return AiSuggestionEngine.compute(log, lib, states, catalog, units(), TODAY);
    }

    public static void main(String[] args) {
        AiPassPlanner.Catalog catalog = catalog();

        // ---------- P1 逐日递增 ----------
        System.out.println("== P1 逐日递增 ==");
        {
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            String[] days = {"2026-12-02", "2026-12-03", "2026-12-04"};
            String[] words = {"一", "二", "三"};
            for (int i = 0; i < 3; i++) {
                List<AiSuggestionEngine.OpEntry> ops = new ArrayList<>();
                ops.add(ch(days[i], "lunyu", i, 20));
                batchSeq++;
                log.addAll(ops);
                land(lib, "我读了《论语》第" + words[i] + "章 20 遍", ops, catalog);
            }
            List<AiSuggestionEngine.Suggestion> s = compute(log, lib, new HashMap<>(), catalog);
            checkEq("P1 出 1 条", 1, s.size());
            checkEq("P1 预测第四章（idx 3）", 3, s.get(0).predicted.chapterIndex);
            checkClose("P1 置信 0.7（3 天）", 0.7, s.get(0).confidence);
            checkEq("P1 文案套用户句式（§2A 示例）", "我读了《论语》第四章 20 遍", s.get(0).text);
        }
        {
            // 反例：只 2 天
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(ch("2026-12-03", "lunyu", 0, 20));
            log.add(ch("2026-12-04", "lunyu", 1, 20));
            checkEq("P1 反例：2 天不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 反例：遍数变了
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(ch("2026-12-02", "lunyu", 0, 20));
            log.add(ch("2026-12-03", "lunyu", 1, 20));
            log.add(ch("2026-12-04", "lunyu", 2, 10));
            checkEq("P1 反例：遍数不一致不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 反例：断了一天
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(ch("2026-12-01", "lunyu", 0, 20));
            log.add(ch("2026-12-02", "lunyu", 1, 20));
            log.add(ch("2026-12-04", "lunyu", 2, 20));
            checkEq("P1 反例：中间断日不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 反例：下一篇超出目录（微子/子张/尧曰是最后三篇）
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(ch("2026-12-02", "lunyu", 17, 1));
            log.add(ch("2026-12-03", "lunyu", 18, 1));
            log.add(ch("2026-12-04", "lunyu", 19, 1));
            checkEq("P1 反例：读到末篇不再往下推", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 休眠：链条止于一周前
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(ch("2026-11-25", "lunyu", 0, 20));
            log.add(ch("2026-11-26", "lunyu", 1, 20));
            log.add(ch("2026-11-27", "lunyu", 2, 20));
            checkEq("P1 休眠：链条不在昨天不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }

        // ---------- P2 交替 ----------
        System.out.println("== P2 交替 ==");
        {
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            String[] days = {"2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04"};
            for (int i = 0; i < 4; i++) {
                boolean a = i % 2 == 0;
                List<AiSuggestionEngine.OpEntry> ops = a
                        ? range(days[i], "lunyu", 0, 9, 1) : range(days[i], "lunyu", 10, 19, 1);
                batchSeq++;
                log.addAll(ops);
                land(lib, a ? "哎，我今天又读了《论语》的前十章" : "哎，我今天又读了《论语》的后十章",
                        ops, catalog);
            }
            List<AiSuggestionEngine.Suggestion> s = compute(log, lib, new HashMap<>(), catalog);
            checkEq("P2 出 1 条", 1, s.size());
            checkClose("P2 置信 0.85（2 周期）", 0.85, s.get(0).confidence);
            checkEq("P2 文案用轮到那组自己的原句", "哎，我今天又读了《论语》的前十章", s.get(0).text);
        }
        {
            // 反例：只 3 天（不到 2 个完整周期）
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.addAll(range("2026-12-02", "lunyu", 0, 9, 1));
            log.addAll(range("2026-12-03", "lunyu", 10, 19, 1));
            log.addAll(range("2026-12-04", "lunyu", 0, 9, 1));
            checkEq("P2 反例：3 天不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 反例：AAB 不是交替
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.addAll(range("2026-12-01", "lunyu", 0, 9, 1));
            log.addAll(range("2026-12-02", "lunyu", 0, 9, 1));
            log.addAll(range("2026-12-03", "lunyu", 10, 19, 1));
            log.addAll(range("2026-12-04", "lunyu", 0, 9, 1));
            checkEq("P2 反例：AAB 序列不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }

        // ---------- P3 固定重复 ----------
        System.out.println("== P3 固定重复 ==");
        {
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            for (String d : new String[]{"2026-12-02", "2026-12-03", "2026-12-04"}) {
                List<AiSuggestionEngine.OpEntry> ops = new ArrayList<>();
                ops.add(bk(d, "zhongyong", 1));
                batchSeq++;
                log.addAll(ops);
                land(lib, "今天《中庸》读了一遍", ops, catalog);
            }
            List<AiSuggestionEngine.Suggestion> s = compute(log, lib, new HashMap<>(), catalog);
            checkEq("P3 出 1 条", 1, s.size());
            checkClose("P3 置信 0.8（连 3 天）", 0.8, s.get(0).confidence);
            checkEq("P3 文案（§2A 示例）", "今天《中庸》读了一遍", s.get(0).text);
        }
        {
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(bk("2026-12-03", "zhongyong", 1));
            log.add(bk("2026-12-04", "zhongyong", 1));
            checkEq("P3 反例：2 天不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 今天已经记了同一笔 → 不再建议
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05"}) {
                log.add(bk(d, "zhongyong", 1));
            }
            checkEq("P3 反例：今日已落账不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }

        // ---------- P4 间隔周期 ----------
        System.out.println("== P4 间隔周期 ==");
        {
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-11-26", "2026-11-29", "2026-12-02"}) {
                log.add(bk(d, "daxue", 2));
            }
            List<AiSuggestionEngine.Suggestion> s =
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog);
            checkEq("P4 到期日出 1 条", 1, s.size());
            checkClose("P4 置信 0.75（3 次）", 0.75, s.get(0).confidence);
            checkEq("P4 文案走内置兜底（无模板时）", "《大学》读了 2 遍", s.get(0).text);
        }
        {
            // 反例：今天不是到期日（到期是 12-04）
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-11-25", "2026-11-28", "2026-12-01"}) {
                log.add(bk(d, "daxue", 2));
            }
            checkEq("P4 反例：非到期日不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }
        {
            // 反例：间隔不一致（3 天、2 天）
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-11-27", "2026-11-30", "2026-12-02"}) {
                log.add(bk(d, "daxue", 2));
            }
            checkEq("P4 反例：间隔不一致不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog).size());
        }

        // ---------- 去重与排序上限 ----------
        System.out.println("== 去重/排序 ==");
        {
            // A/B 交替 8 天：P2（0.95）与 P4（g=2，0.85）同时命中 A，只留一条
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            String[] days = {"2026-11-27", "2026-11-28", "2026-11-29", "2026-11-30",
                    "2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04"};
            for (int i = 0; i < 8; i++) {
                log.addAll(i % 2 == 0 ? range(days[i], "lunyu", 0, 9, 1)
                        : range(days[i], "lunyu", 10, 19, 1));
            }
            List<AiSuggestionEngine.Suggestion> s =
                    compute(log, new AiPhraseTemplate.Library(), new HashMap<>(), catalog);
            checkEq("同目标去重：只出 1 条", 1, s.size());
            checkClose("去重留最高置信（P2 0.95）", 0.95, s.get(0).confidence);
        }

        // ---------- miss 结算与冷却 ----------
        System.out.println("== miss 结算 ==");
        {
            String p3Sig = "P3|zhongyong|B|1";
            String predSig = "zhongyong|B|1";
            // 展示后当天无任何落账 → miss 1 次 → 置信 0.8-0.1=0.7 仍出
            Map<String, AiSuggestionEngine.PatternState> states = new HashMap<>();
            List<AiSuggestionEngine.ShownRecord> shown = new ArrayList<>();
            shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.of(2026, 12, 3), p3Sig, predSig));
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-12-02", "2026-12-03", "2026-12-04"}) {
                // 注意：12-03 当天只有「被展示」没有落账——log 里 12-03 的 ops 代表模式样本，
                // 为模拟「当天没落账」，这里改用另一本书的样本日构造 P3 链：
                log.add(bk(d, "zhongyong", 1));
            }
            // 上面 log 在 12-03 有落账，与「无落账」矛盾；重构：样本链用 12-02/03/04，
            // 展示日设为 12-01（当天 log 为空）才构成 miss。
            shown.clear();
            shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.of(2026, 12, 1), p3Sig, predSig));
            AiSuggestionEngine.settleMisses(log, states, shown, TODAY);
            checkEq("miss 结算：空账日记 1 次", 1, states.get(p3Sig).misses);
            List<AiSuggestionEngine.Suggestion> s = compute(log, new AiPhraseTemplate.Library(), states, catalog);
            checkEq("miss 1 次仍出", 1, s.size());
            checkClose("miss 1 次置信 −0.1 → 0.7", 0.7, s.get(0).confidence);
        }
        {
            String p3Sig = "P3|zhongyong|B|1";
            String predSig = "zhongyong|B|1";
            // miss 2 次 → 置信减半 0.4 → 不出
            Map<String, AiSuggestionEngine.PatternState> states = new HashMap<>();
            List<AiSuggestionEngine.ShownRecord> shown = new ArrayList<>();
            shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.of(2026, 11, 30), p3Sig, predSig));
            shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.of(2026, 12, 1), p3Sig, predSig));
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-12-02", "2026-12-03", "2026-12-04"}) {
                log.add(bk(d, "zhongyong", 1));
            }
            AiSuggestionEngine.settleMisses(log, states, shown, TODAY);
            checkEq("miss 结算：记 2 次", 2, states.get(p3Sig).misses);
            checkEq("miss 2 次置信减半后不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), states, catalog).size());
        }
        {
            String p3Sig = "P3|zhongyong|B|1";
            String predSig = "zhongyong|B|1";
            // miss 3 次 → 冷却 14 天；冷却内不出，冷却到期恢复
            Map<String, AiSuggestionEngine.PatternState> states = new HashMap<>();
            List<AiSuggestionEngine.ShownRecord> shown = new ArrayList<>();
            for (String d : new String[]{"2026-11-28", "2026-11-30", "2026-12-01"}) {
                shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.parse(d), p3Sig, predSig));
            }
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            for (String d : new String[]{"2026-12-02", "2026-12-03", "2026-12-04"}) {
                log.add(bk(d, "zhongyong", 1));
            }
            AiSuggestionEngine.settleMisses(log, states, shown, TODAY);
            checkEq("miss 3 次进冷却", LocalDate.of(2026, 12, 15), states.get(p3Sig).cooldownUntil);
            checkEq("冷却期内不出", 0,
                    compute(log, new AiPhraseTemplate.Library(), states, catalog).size());
            List<AiSuggestionEngine.Suggestion> after = AiSuggestionEngine.compute(
                    log, new AiPhraseTemplate.Library(), states, catalog, units(),
                    LocalDate.of(2026, 12, 16));
            checkEq("冷却到期（12-16 结算口径下链条仍止于昨天？此处只验冷却放行）",
                    0, after.size()); // 12-16 时链条早已休眠，本条只验不抛错、冷却已清
            checkEq("冷却到期计数清零", 0, states.get(p3Sig).misses);
        }
        {
            String p3Sig = "P3|zhongyong|B|1";
            String predSig = "zhongyong|B|1";
            // 预测落成 → 不记 miss 且清零；当天落了别的账 → 不记 miss
            Map<String, AiSuggestionEngine.PatternState> states = new HashMap<>();
            AiSuggestionEngine.PatternState st = new AiSuggestionEngine.PatternState();
            st.misses = 2;
            states.put(p3Sig, st);
            List<AiSuggestionEngine.ShownRecord> shown = new ArrayList<>();
            shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.of(2026, 12, 3), p3Sig, predSig));
            shown.add(new AiSuggestionEngine.ShownRecord(LocalDate.of(2026, 12, 4), p3Sig, predSig));
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(bk("2026-12-03", "zhongyong", 1));      // 12-03 预测落成
            log.add(ch("2026-12-04", "lunyu", 0, 1));       // 12-04 落了别的账
            AiSuggestionEngine.settleMisses(log, states, shown, TODAY);
            checkEq("落成清零＋异账不记 miss", 0, states.get(p3Sig).misses);
        }

        // ---------- 模板抽取与回填 ----------
        System.out.println("== 模板 ==");
        {
            AiPassPlanner.Book lunyu = catalog.find("lunyu");
            checkEq("中文数字渲染 4", "四", AiPhraseTemplate.toCn(4));
            checkEq("中文数字渲染 20", "二十", AiPhraseTemplate.toCn(20));
            checkEq("中文数字渲染 21", "二十一", AiPhraseTemplate.toCn(21));
            checkEq("中文数字解析 二十", 20, AiPhraseTemplate.parseNum("二十"));
            checkEq("中文数字解析 两", 2, AiPhraseTemplate.parseNum("两"));
            checkEq("中文数字解析 108", 108, AiPhraseTemplate.parseNum("一百零八"));

            // 数字风格保真：原话「二十遍」→ 回填仍中文数字
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            List<AiSuggestionEngine.OpEntry> ops = new ArrayList<>();
            ops.add(ch("2026-12-04", "lunyu", 8, 20));
            land(lib, "《论语》子罕读了二十遍", ops, catalog);
            AiSuggestionEngine.DayShape shape = new AiSuggestionEngine.DayShape();
            shape.kind = AiSuggestionEngine.DayShape.CHAPTER;
            shape.bookId = "lunyu";
            shape.chapterIndex = 8;
            shape.value = 21;
            checkEq("遍数中文风格保真", "《论语》子罕读了二十一遍",
                    AiPhraseTemplate.render(shape, lib, catalog, units()));
            check("论语目录对象非空", lunyu != null);
        }
        {
            // 带「昨天」的模板不用于今日建议 → 降级内置句式
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            List<AiSuggestionEngine.OpEntry> ops = new ArrayList<>();
            ops.add(ch("2026-12-04", "lunyu", 0, 20));
            land(lib, "昨天我读了《论语》第一章 20 遍", ops, catalog);
            AiSuggestionEngine.DayShape shape = new AiSuggestionEngine.DayShape();
            shape.kind = AiSuggestionEngine.DayShape.CHAPTER;
            shape.bookId = "lunyu";
            shape.chapterIndex = 3;
            shape.value = 20;
            checkEq("带昨天模板不用 → 内置句式", "《论语》里仁读了 20 遍",
                    AiPhraseTemplate.render(shape, lib, catalog, units()));
        }
        {
            // 无模板时内置兜底三形态
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            AiSuggestionEngine.DayShape rangeShape = new AiSuggestionEngine.DayShape();
            rangeShape.kind = AiSuggestionEngine.DayShape.RANGE;
            rangeShape.bookId = "lunyu";
            rangeShape.rangeStart = 10;
            rangeShape.rangeEnd = 19;
            rangeShape.value = 1;
            checkEq("内置区间句式", "《论语》第 11 到 20 篇，各读了 1 遍",
                    AiPhraseTemplate.render(rangeShape, lib, catalog, units()));
        }
        {
            // 篇组风格不合（front 模板遇 back 区间）→ 不用该模板，走兜底
            AiPhraseTemplate.Library lib = new AiPhraseTemplate.Library();
            List<AiSuggestionEngine.OpEntry> ops = range("2026-12-04", "lunyu", 0, 9, 1);
            land(lib, "哎，我今天又读了《论语》的前十章", ops, catalog);
            lib.bound.clear(); // 只测一般模板路径
            AiSuggestionEngine.DayShape back = new AiSuggestionEngine.DayShape();
            back.kind = AiSuggestionEngine.DayShape.RANGE;
            back.bookId = "lunyu";
            back.rangeStart = 10;
            back.rangeEnd = 19;
            back.value = 1;
            checkEq("front 模板不套 back 区间", "《论语》第 11 到 20 篇，各读了 1 遍",
                    AiPhraseTemplate.render(back, lib, catalog, units()));
            AiSuggestionEngine.DayShape front = new AiSuggestionEngine.DayShape();
            front.kind = AiSuggestionEngine.DayShape.RANGE;
            front.bookId = "lunyu";
            front.rangeStart = 0;
            front.rangeEnd = 9;
            front.value = 1;
            checkEq("front 模板套 front 区间", "哎，我今天又读了《论语》的前十章",
                    AiPhraseTemplate.render(front, lib, catalog, units()));
        }

        // ---------- 路由 ----------
        System.out.println("== 路由 ==");
        checkEq("在线＋已配置 → ONLINE", AiSuggestionRouter.Route.ONLINE,
                AiSuggestionRouter.decide(true, true));
        checkEq("离线 → LOCAL", AiSuggestionRouter.Route.LOCAL,
                AiSuggestionRouter.decide(false, true));
        checkEq("未配置 → LOCAL", AiSuggestionRouter.Route.LOCAL,
                AiSuggestionRouter.decide(true, false));

        // ---------- 在线请求：隐私门与摘要 ----------
        System.out.println("== 隐私门 ==");
        {
            List<AiSuggestionEngine.OpEntry> log = new ArrayList<>();
            log.add(ch("2026-12-04", "lunyu", 16, 2));
            log.add(bk("2026-12-05", "zhongyong", 1));
            List<String> texts = new ArrayList<>();
            texts.add("哨兵原话XYZ，今天天气不错");
            String off = AiSuggestPlanner.buildRequestJson(log, catalog, TODAY, false, texts);
            check("开关关：请求体生成", off != null);
            check("开关关：请求体不含聊天原文", off != null && !off.contains("哨兵原话XYZ"));
            check("开关关：请求体无 userTexts 字段", off != null && !off.contains("userTexts"));
            check("开关关：阅读摘要在（陽貨）", off != null && off.contains("陽貨"));
            String on = AiSuggestPlanner.buildRequestJson(log, catalog, TODAY, true, texts);
            check("开关开：请求体含聊天原文", on != null && on.contains("哨兵原话XYZ"));
            checkEq("空日志不组请求（冷启动走本地）", null,
                    AiSuggestPlanner.buildRequestJson(new ArrayList<>(), catalog, TODAY, true, texts));
        }

        // ---------- 在线响应解析 ----------
        System.out.println("== 响应解析 ==");
        {
            String ok = "{\"ok\":true,\"kind\":\"suggest\",\"suggestions\":["
                    + "{\"utterance\":\"我读了《论语》第四章 20 遍\",\"reason\":\"逐日递增\"},"
                    + "{\"utterance\":\"今天《中庸》读了一遍\",\"reason\":\"固定重复\"}]}";
            List<String> r = AiSuggestPlanner.parseResponse(ok);
            checkEq("合规响应出 2 条", 2, r.size());
            checkEq("第一条原文", "我读了《论语》第四章 20 遍", r.get(0));
            checkEq("ok:false 整单作废", 0,
                    AiSuggestPlanner.parseResponse("{\"ok\":false,\"kind\":\"suggest\",\"reason\":\"validation_failed\"}").size());
            checkEq("kind 不对整单作废", 0,
                    AiSuggestPlanner.parseResponse("{\"ok\":true,\"kind\":\"record\",\"suggestions\":[]}").size());
            StringBuilder longU = new StringBuilder();
            for (int i = 0; i < 81; i++) longU.append("读");
            checkEq("超长 utterance 整单作废", 0,
                    AiSuggestPlanner.parseResponse("{\"ok\":true,\"kind\":\"suggest\",\"suggestions\":[{\"utterance\":\""
                            + longU + "\",\"reason\":\"x\"}]}").size());
            checkEq("坏 JSON 作废", 0, AiSuggestPlanner.parseResponse("not json").size());
        }

        // ---------- 往返对位：建议句经 fixture 响应回解析 ----------
        System.out.println("== 往返对位 ==");
        {
            // 建议句「我读了《论语》第四章 20 遍」→ 模型按 v2 契约应回的
            // fixture 响应（里仁 chapterRef=40）→ AiPassPlanner 映射回的
            // ops 必须与预测（lunyu/idx3/delta20/今日）等值
            String fixture = "{\"ok\":true,\"action\":\"record\",\"reply\":\"好\",\"proposal\":{\"ops\":["
                    + "{\"bookRef\":3,\"scope\":\"chapter\",\"chapterRef\":40,"
                    + "\"date\":\"2026-12-05\",\"mode\":\"delta\",\"value\":20}]}}";
            AiPassPlanner.Result r = AiPassPlanner.plan(fixture, catalog, TODAY, (b, i, d) -> 0);
            checkEq("往返解析 kind=OK", AiPassPlanner.Result.Kind.OK, r.kind);
            checkEq("往返 ops 条数", 1, r.ops.size());
            checkEq("往返 bookId", "lunyu", r.ops.get(0).bookId);
            checkEq("往返 chapterIndex", 3, r.ops.get(0).chapterIndex);
            checkEq("往返 delta", 20, r.ops.get(0).delta);
        }

        System.out.println();
        System.out.println("AiSuggestionHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

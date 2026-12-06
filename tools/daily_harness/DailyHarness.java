import com.ti.songdu.DailyAnchor;
import com.ti.songdu.DailyPicker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 今日一句桌面 harness：直驱 DailyPicker（选句轮换）与 DailyAnchor（锚句匹配）本体。
 * 运行：javac -d <out> -sourcepath app/src/main/java tools/daily_harness/DailyHarness.java
 *       java -cp <out> DailyHarness
 */
public class DailyHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    static String day(int i) { return String.format("2026-12-%02d", i); }

    public static void main(String[] args) {
        List<String> all = Arrays.asList("dx01", "dx02", "ly01", "ly02", "ly03");
        List<String> ly = Arrays.asList("ly01", "ly02", "ly03");
        List<String> none = Collections.emptyList();

        System.out.println("[无笔记：只用精选，正在读的书优先]");
        DailyPicker.State st = new DailyPicker.State();
        DailyPicker.Pick p = DailyPicker.pick(st, day(1), none, "lunyu", ly, all);
        check("第一天取论语池第一句", p != null && "curated".equals(p.kind) && "ly01".equals(p.key));
        p = DailyPicker.pick(st, day(1), none, "lunyu", ly, all);
        check("同一天再问还是同一句", "ly01".equals(p.key));
        p = DailyPicker.pick(st, day(2), none, "lunyu", ly, all);
        check("第二天前进到 ly02", "ly02".equals(p.key));
        DailyPicker.pick(st, day(3), none, "lunyu", ly, all);
        p = DailyPicker.pick(st, day(4), none, "lunyu", ly, all);
        check("池轮完后循环回 ly01", "ly01".equals(p.key));
        p = DailyPicker.pick(st, day(5), none, "zhongyong", none, all);
        check("正在读的书没有精选→退到全部精选", "curated".equals(p.kind) && all.contains(p.key) && "dx01".equals(p.key));

        System.out.println("[有笔记：先轮一遍笔记]");
        List<String> notes = Arrays.asList("lunyu|s3", "daxue|s16");
        st = new DailyPicker.State();
        p = DailyPicker.pick(st, day(1), notes, "lunyu", ly, all);
        check("第 1 天：笔记 1", "note".equals(p.kind) && "lunyu|s3".equals(p.key));
        p = DailyPicker.pick(st, day(2), notes, "lunyu", ly, all);
        check("第 2 天：笔记 2", "note".equals(p.kind) && "daxue|s16".equals(p.key));
        check("两条笔记后标记一轮完成", st.noteRoundDone);

        System.out.println("[笔记轮完后：一天精选、一天笔记交替]");
        List<String> kinds = new ArrayList<>();
        for (int d = 3; d <= 8; d++) kinds.add(DailyPicker.pick(st, day(d), notes, "lunyu", ly, all).kind);
        check("第 3–8 天来源交替：精选/笔记/精选/笔记/精选/笔记",
                kinds.equals(Arrays.asList("curated", "note", "curated", "note", "curated", "note")));

        System.out.println("[边界]");
        st = new DailyPicker.State();
        check("笔记与精选都空→null", DailyPicker.pick(st, day(1), none, "x", none, none) == null);
        check("返回 null 不改状态", st.date == null && st.noteCursor == 0);
        st = new DailyPicker.State();
        p = DailyPicker.pick(st, day(1), notes, "x", none, none);
        check("只有笔记没有精选→笔记", "note".equals(p.kind));
        // 当天那条笔记被删：重挑，不返回已不存在的键
        st = new DailyPicker.State();
        DailyPicker.pick(st, day(1), notes, "lunyu", ly, all);
        p = DailyPicker.pick(st, day(1), Arrays.asList("daxue|s16"), "lunyu", ly, all);
        check("当天的笔记删了→换一条仍存在的", p != null && !"lunyu|s3".equals(p.key));
        // 新增笔记排在末尾，轮完后照样会轮到
        st = new DailyPicker.State();
        List<String> n3 = Arrays.asList("a|1", "a|2", "a|3");
        java.util.Set<String> seen = new java.util.HashSet<>();
        DailyPicker.pick(st, day(1), Arrays.asList("a|1", "a|2"), "lunyu", ly, all);
        DailyPicker.pick(st, day(2), Arrays.asList("a|1", "a|2"), "lunyu", ly, all);
        for (int d = 3; d <= 12; d++) {
            DailyPicker.Pick q = DailyPicker.pick(st, day(d), n3, "lunyu", ly, all);
            if ("note".equals(q.kind)) seen.add(q.key);
        }
        check("后加的笔记 a|3 也会轮到", seen.contains("a|3"));

        System.out.println("[锚句匹配]");
        List<String> s = Arrays.asList("子曰：「學而時習之，不亦說乎？」", "子曰：「溫故而知新，可以為師矣。」");
        List<String> sS = Arrays.asList("子曰：「学而时习之，不亦说乎？」", "子曰：「温故而知新，可以为师矣。」");
        check("简体锚句命中简体句", DailyAnchor.find(sS, s, "温故而知新") == 1);
        check("只有繁体句时用繁体锚句也能命中", DailyAnchor.find(null, s, "溫故而知新") == 1);
        check("锚句带标点也能命中", DailyAnchor.find(sS, s, "学而时习之，不亦") == 0);
        check("找不到→-1", DailyAnchor.find(sS, s, "己所不欲") == -1);
        check("空锚句→-1", DailyAnchor.find(sS, s, "，。") == -1);
        check("笔记句含锚句", DailyAnchor.sentenceHasAnchor("子曰：「溫故而知新，可以為師矣。」", "溫故而知新"));
        check("norm 去标点空白", DailyAnchor.norm(" 吾日三省吾身： 为人谋").equals("吾日三省吾身为人谋"));

        System.out.println("DailyHarness: " + passed + "/" + (passed + failed));
        if (failed > 0) System.exit(1);
    }
}

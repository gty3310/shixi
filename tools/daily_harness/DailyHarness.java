import com.ti.songdu.DailyAnchor;
import com.ti.songdu.DailyPicker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    /** 精选 id → 书 id（按前缀：dx 大学、zy 中庸、ly 论语、mz 孟子、dd 道德经、tj 坛经） */
    static Map<String, String> curated(String... ids) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String id : ids) {
            String pre = id.substring(0, 2);
            m.put(id, pre.equals("dx") ? "daxue" : pre.equals("zy") ? "zhongyong" : pre.equals("ly") ? "lunyu"
                    : pre.equals("mz") ? "mengzi" : pre.equals("dd") ? "daodejing" : "tanjing");
        }
        return m;
    }

    static Set<String> books(String... ids) { return new HashSet<>(Arrays.asList(ids)); }

    public static void main(String[] args) {
        Map<String, String> all = curated("dx01", "dx02", "ly01", "ly02", "ly03");
        Set<String> ownAll = books("daxue", "zhongyong", "lunyu", "mengzi", "daodejing", "tanjing");
        Map<String, String> noCur = Collections.emptyMap();
        List<String> none = Collections.emptyList();

        System.out.println("[无笔记：只用精选，正在读的书优先]");
        DailyPicker.State st = new DailyPicker.State();
        DailyPicker.Pick p = DailyPicker.pick(st, day(1), none, "lunyu", all, ownAll);
        check("第一天取论语池第一句", p != null && "curated".equals(p.kind) && "ly01".equals(p.key));
        p = DailyPicker.pick(st, day(1), none, "lunyu", all, ownAll);
        check("同一天再问还是同一句", "ly01".equals(p.key));
        p = DailyPicker.pick(st, day(2), none, "lunyu", all, ownAll);
        check("第二天前进到 ly02", "ly02".equals(p.key));
        DailyPicker.pick(st, day(3), none, "lunyu", all, ownAll);
        p = DailyPicker.pick(st, day(4), none, "lunyu", all, ownAll);
        check("池轮完后循环回 ly01", "ly01".equals(p.key));
        p = DailyPicker.pick(st, day(5), none, "zhongyong", all, ownAll);
        check("正在读的书没有精选→退到全部精选", "curated".equals(p.kind) && all.containsKey(p.key) && "dx01".equals(p.key));

        System.out.println("[有笔记：先轮一遍笔记]");
        List<String> notes = Arrays.asList("lunyu|s3", "daxue|s16");
        st = new DailyPicker.State();
        p = DailyPicker.pick(st, day(1), notes, "lunyu", all, ownAll);
        check("第 1 天：笔记 1", "note".equals(p.kind) && "lunyu|s3".equals(p.key));
        p = DailyPicker.pick(st, day(2), notes, "lunyu", all, ownAll);
        check("第 2 天：笔记 2", "note".equals(p.kind) && "daxue|s16".equals(p.key));
        check("两条笔记后标记一轮完成", st.noteRoundDone);

        System.out.println("[笔记轮完后：一天精选、一天笔记交替]");
        List<String> kinds = new ArrayList<>();
        for (int d = 3; d <= 8; d++) kinds.add(DailyPicker.pick(st, day(d), notes, "lunyu", all, ownAll).kind);
        check("第 3–8 天来源交替：精选/笔记/精选/笔记/精选/笔记",
                kinds.equals(Arrays.asList("curated", "note", "curated", "note", "curated", "note")));

        System.out.println("[边界]");
        st = new DailyPicker.State();
        check("笔记与精选都空→null", DailyPicker.pick(st, day(1), none, "x", noCur, ownAll) == null);
        check("返回 null 不改状态", st.date == null && st.noteCursor == 0);
        st = new DailyPicker.State();
        p = DailyPicker.pick(st, day(1), notes, "x", noCur, ownAll);
        check("只有笔记没有精选→笔记", "note".equals(p.kind));
        // 当天那条笔记被删：重挑，不返回已不存在的键
        st = new DailyPicker.State();
        DailyPicker.pick(st, day(1), notes, "lunyu", all, ownAll);
        p = DailyPicker.pick(st, day(1), Arrays.asList("daxue|s16"), "lunyu", all, ownAll);
        check("当天的笔记删了→换一条仍存在的", p != null && !"lunyu|s3".equals(p.key));
        // 新增笔记排在末尾，轮完后照样会轮到
        st = new DailyPicker.State();
        List<String> n3 = Arrays.asList("a|1", "a|2", "a|3");
        java.util.Set<String> seen = new java.util.HashSet<>();
        DailyPicker.pick(st, day(1), Arrays.asList("a|1", "a|2"), "lunyu", all, ownAll);
        DailyPicker.pick(st, day(2), Arrays.asList("a|1", "a|2"), "lunyu", all, ownAll);
        for (int d = 3; d <= 12; d++) {
            DailyPicker.Pick q = DailyPicker.pick(st, day(d), n3, "lunyu", all, ownAll);
            if ("note".equals(q.kind)) seen.add(q.key);
        }
        check("后加的笔记 a|3 也会轮到", seen.contains("a|3"));

        System.out.println("[按书库过滤：只展示已有的书的精选]");
        Map<String, String> six = curated("dx01", "dx02", "zy01", "zy02", "ly01", "ly02",
                "mz01", "mz02", "dd01", "dd02", "tj01", "tj02");
        Set<String> dxLy = books("daxue", "lunyu");
        boolean onlyOwned = true;
        for (String reading : Arrays.asList("lunyu", "daxue", "mengzi", "all")) {
            for (List<String> ns : Arrays.asList(none, Arrays.asList("lunyu|s3", "daxue|s16"))) {
                st = new DailyPicker.State();
                for (int d = 1; d <= 400; d++) {
                    DailyPicker.Pick q = DailyPicker.pick(st, String.valueOf(d), ns, reading, six, dxLy);
                    if (q == null) { onlyOwned = false; break; }
                    if ("curated".equals(q.kind) && !(q.key.startsWith("dx") || q.key.startsWith("ly"))) onlyOwned = false;
                }
            }
        }
        check("书库只有大学、论语：400 天、各种正在读/有无笔记，从不出其他四本的精选", onlyOwned);
        st = new DailyPicker.State();
        p = DailyPicker.pick(st, day(1), none, "mengzi", six, dxLy);
        check("正在读的书不在书库（如刚删）→退到已有各书的精选", p != null && (p.key.startsWith("dx") || p.key.startsWith("ly")));
        st = new DailyPicker.State();
        DailyPicker.pick(st, day(1), none, "lunyu", six, books("daxue", "lunyu", "mengzi"));
        st.key = "mz01"; st.kind = "curated";
        p = DailyPicker.pick(st, day(1), none, "lunyu", six, dxLy);
        check("当天那句的书被删了→同一天也重挑已有的书", !"mz01".equals(p.key) && (p.key.startsWith("dx") || p.key.startsWith("ly")));
        st = new DailyPicker.State();
        check("书库一本精选书都没有、也无笔记→null", DailyPicker.pick(st, day(1), none, "all", six, books("zhuangzi")) == null);
        st = new DailyPicker.State();
        p = DailyPicker.pick(st, day(1), Arrays.asList("lunyu|s3"), "all", six, books());
        check("书库无精选书但有笔记→笔记照常", p != null && "note".equals(p.kind));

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

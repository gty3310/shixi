import com.ti.songdu.NotesStore;
import com.ti.songdu.SentenceSelection;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;

/**
 * 选句模式桌面 harness：
 *  1. SentenceSelection 选区规则（长按进入、点按连段／回缩、退出）；
 *  2. NotesStore 多句笔记：setMark／setNote 互不覆盖、段的存取与重载、旧格式兼容、
 *     删笔记清段、空条目自动删除。
 *
 * 跑法（NotesStore 引用 android.content.Context 与 org.json，需 android-all/android.jar；
 * org.json 用仓内 json jar）：
 *   javac -encoding UTF-8 -cp <android-all.jar>:tools/model_harness/lib/json-20231013.jar \
 *     -d /tmp/sel -sourcepath app/src/main/java tools/select_harness/SelectHarness.java
 *   java -cp /tmp/sel:<android-all.jar>:tools/model_harness/lib/json-20231013.jar SelectHarness
 */
public class SelectHarness {
    static int pass = 0, fail = 0;

    static void check(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  PASS " + name); }
        else { fail++; System.out.println("  FAIL " + name); }
    }

    static boolean range(SentenceSelection s, int a, int b) {
        return s.active() && s.first() == a && s.last() == b;
    }

    public static void main(String[] args) throws Exception {
        selection();
        notes();
        System.out.println("SelectHarness: " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }

    static void selection() {
        System.out.println("== 选区规则 ==");
        SentenceSelection s = new SentenceSelection();
        check("初始不在选句模式", !s.active() && s.count() == 0);
        check("未进入时点按无效", !s.tap(3) && !s.active());
        check("长按进入并选中这一句", s.longPress(5) && range(s, 5, 5) && s.count() == 1);
        check("点后面的句子：连到那一句", s.tap(8) && range(s, 5, 8));
        check("点前面的句子：连到那一句", s.tap(3) && range(s, 3, 8) && s.count() == 6);
        check("点选区中间：不变", !s.tap(6) && range(s, 3, 8));
        check("点末句：往回缩一句", s.tap(8) && range(s, 3, 7));
        check("点首句：往后缩一句", s.tap(3) && range(s, 4, 7));
        s.tap(7); s.tap(6); s.tap(5);
        check("缩到只剩一句", range(s, 4, 4));
        check("只剩一句时再点它：不变、不退出", !s.tap(4) && range(s, 4, 4));
        check("选句模式里再长按＝点按", s.longPress(9) && range(s, 4, 9));
        check("contains 只认选区内", s.contains(4) && s.contains(9) && !s.contains(3) && !s.contains(10));
        s.clamp(7);
        check("内容变短：选区钳到末句", range(s, 4, 6));
        s.clamp(3);
        check("钳空：退出选句模式", !s.active());
        s.longPress(2);
        s.clear();
        check("完成：清空选区", !s.active() && s.count() == 0);
        check("负下标无效", !s.longPress(-1) && !s.active());
    }

    static Object store(File f) throws Exception {
        Class<?> c = NotesStore.class;
        Constructor<?> k = c.getDeclaredConstructor(File.class);
        k.setAccessible(true);
        return k.newInstance(f);
    }

    static Object item(Object ns, String book, String sent) throws Exception {
        return ns.getClass().getMethod("getItem", String.class, String.class).invoke(ns, book, sent);
    }

    static Object field(Object it, String name) throws Exception {
        return it.getClass().getField(name).get(it);
    }

    static boolean isRange(Object it) throws Exception {
        return (Boolean) it.getClass().getMethod("isRange").invoke(it);
    }

    static String display(Object it) throws Exception {
        return (String) it.getClass().getMethod("displayText").invoke(it);
    }

    static void setMark(Object ns, String sent, int flat, int mark) throws Exception {
        ns.getClass().getMethod("setMark", String.class, String.class, String.class, int.class,
                String.class, int.class).invoke(ns, "lunyu", "c9", sent, flat, "句" + flat, mark);
    }

    static void setNote(Object ns, String sent, int flat, String end, int endFlat, String text,
                        String note) throws Exception {
        ns.getClass().getMethod("setNote", String.class, String.class, String.class, int.class,
                String.class, String.class, int.class, String.class, String.class,
                List.class, int.class)
                .invoke(ns, "lunyu", "c9", sent, flat, "句" + flat, end, endFlat, text, note, null, -1);
    }

    @SuppressWarnings("unchecked")
    static List<Object> notesFor(Object ns) throws Exception {
        Method m = ns.getClass().getMethod("notesForBook", String.class);
        return (List<Object>) m.invoke(ns, "lunyu");
    }

    static void notes() throws Exception {
        System.out.println("== 多句笔记存储 ==");
        File dir = Files.createTempDirectory("notes_h").toFile();
        File f = new File(dir, "notes.json");
        Object ns = store(f);

        setNote(ns, "s3", 3, "s5", 5, "句3句4句5", "三句连读的体会");
        Object it = item(ns, "lunyu", "s3");
        check("多句笔记存在段首句", it != null && isRange(it));
        check("段尾句与整段文本存下", "s5".equals(field(it, "endSentId"))
                && (Integer) field(it, "endFlat") == 5);
        check("displayText 为整段", "句3句4句5".equals(display(it)));
        check("段内其余句不另存条目", item(ns, "lunyu", "s4") == null && item(ns, "lunyu", "s5") == null);

        setMark(ns, "s3", 3, 2);
        it = item(ns, "lunyu", "s3");
        check("给段首句标色：笔记与段不被冲掉", isRange(it) && "三句连读的体会".equals(field(it, "note"))
                && (Integer) field(it, "mark") == 2);

        setNote(ns, "s3", 3, "s5", 5, "句3句4句5", "改过的体会");
        it = item(ns, "lunyu", "s3");
        check("改笔记：标色不被冲掉", (Integer) field(it, "mark") == 2 && "改过的体会".equals(field(it, "note")));

        setNote(ns, "s8", 8, "", -1, "", "单句笔记");
        Object one = item(ns, "lunyu", "s8");
        check("单句笔记：不是段、displayText 为本句", !isRange(one) && "句8".equals(display(one)));
        setNote(ns, "s9", 9, "s9", 9, "句9", "段首段尾同一句");
        check("段首＝段尾按单句存", !isRange(item(ns, "lunyu", "s9")));

        setMark(ns, "s12", 12, 1);
        check("只标色的句子不算笔记", notesFor(ns).size() == 3);

        Object ns2 = store(f);
        Object r = item(ns2, "lunyu", "s3");
        check("重载后段仍在", r != null && isRange(r) && "s5".equals(field(r, "endSentId"))
                && (Integer) field(r, "endFlat") == 5 && "句3句4句5".equals(display(r)));
        check("重载后单句笔记仍是单句", !isRange(item(ns2, "lunyu", "s8")));

        setNote(ns2, "s3", 3, "s5", 5, "句3句4句5", "");
        r = item(ns2, "lunyu", "s3");
        check("删笔记：段一并清掉，标色留着", r != null && !isRange(r) && (Integer) field(r, "mark") == 2);
        setMark(ns2, "s3", 3, 0);
        check("标色也取消：整条删除", item(ns2, "lunyu", "s3") == null);
        setNote(ns2, "s8", 8, "", -1, "", "  ");
        check("笔记写成空白：无标色则整条删除", item(ns2, "lunyu", "s8") == null);

        File old = new File(dir, "old.json");
        Files.write(old.toPath(), ("{\"items\":[{\"bookId\":\"daxue\",\"sentId\":\"d1\",\"chapterId\":\"c1\","
                + "\"flat\":1,\"sentText\":\"大学之道\",\"mark\":1,\"note\":\"旧笔记\","
                + "\"createdAt\":1,\"updatedAt\":2}]}").getBytes("UTF-8"));
        Object ns3 = store(old);
        Object o = item(ns3, "daxue", "d1");
        check("旧格式（无段字段）读作单句笔记", o != null && !isRange(o) && "旧笔记".equals(field(o, "note"))
                && "大学之道".equals(display(o)) && (Integer) field(o, "mark") == 1);
        String saved = new String(Files.readAllBytes(f.toPath()), "UTF-8");
        check("单句条目落盘不写段字段", !saved.contains("\"endSentId\":\"\""));
        tags(dir);
    }

    static void setNoteFull(Object ns, String sent, int flat, String note, List<String> tags, int vis)
            throws Exception {
        ns.getClass().getMethod("setNote", String.class, String.class, String.class, int.class,
                String.class, String.class, int.class, String.class, String.class,
                List.class, int.class)
                .invoke(ns, "lunyu", "c9", sent, flat, "句" + flat, "", -1, "", note, tags, vis);
    }

    @SuppressWarnings("unchecked")
    static List<String> vocab(Object ns) throws Exception {
        return (List<String>) ns.getClass().getMethod("tagVocabulary").invoke(ns);
    }

    static String addTag(Object ns, String t) throws Exception {
        return (String) ns.getClass().getMethod("addCustomTag", String.class).invoke(ns, t);
    }

    @SuppressWarnings("unchecked")
    static void tags(File dir) throws Exception {
        System.out.println("== 笔记标签与可见范围 ==");
        File f = new File(dir, "tags.json");
        Object ns = store(f);
        check("词表先是五个预设", vocab(ns).equals(java.util.Arrays.asList("疑问", "有待实践", "心得", "要背熟", "存疑待查")));
        setNoteFull(ns, "s1", 1, "体会", java.util.Arrays.asList("疑问", " #心得 ", "疑问", ""), 0);
        Object it = item(ns, "lunyu", "s1");
        check("标签规整：去 #、去空白、去重、去空", ((List<String>) field(it, "tags")).equals(java.util.Arrays.asList("疑问", "心得")));
        check("可见范围存下", (Integer) field(it, "visibility") == 0);
        setNoteFull(ns, "s1", 1, "改了正文", null, -1);
        it = item(ns, "lunyu", "s1");
        check("tags=null、vis<0：标签与范围不动", ((List<String>) field(it, "tags")).size() == 2
                && (Integer) field(it, "visibility") == 0 && "改了正文".equals(field(it, "note")));
        setNoteFull(ns, "s1", 1, "改了正文", java.util.Arrays.asList("有待实践"), 2);
        it = item(ns, "lunyu", "s1");
        check("改标签与范围", ((List<String>) field(it, "tags")).equals(java.util.Arrays.asList("有待实践"))
                && (Integer) field(it, "visibility") == 2);
        setNoteFull(ns, "s1", 1, "x", null, 7);
        check("非法范围值不写入", (Integer) field(item(ns, "lunyu", "s1"), "visibility") == 2);
        check("新建标签：规整后返回", "问老师".equals(addTag(ns, "  ＃问老师 ")));
        check("预设标签不重复记", "疑问".equals(addTag(ns, "疑问")));
        check("空标签不合法", "".equals(addTag(ns, " # ")));
        check("超长截到 8 字", "一二三四五六七八".equals(addTag(ns, "一二三四五六七八九十")));
        setNoteFull(ns, "s2", 2, "别的笔记", java.util.Arrays.asList("课上听来"), 0);
        List<String> v = vocab(ns);
        check("词表：预设→自建→笔记里用到的", v.indexOf("问老师") == 5 && v.indexOf("一二三四五六七八") == 6
                && v.indexOf("课上听来") == 7 && v.size() == 8);
        Object ns2 = store(f);
        Object r = item(ns2, "lunyu", "s1");
        check("重载：标签与范围仍在", ((List<String>) field(r, "tags")).equals(java.util.Arrays.asList("有待实践"))
                && (Integer) field(r, "visibility") == 2);
        check("重载：自建标签仍在词表里", vocab(ns2).contains("问老师"));
        setNoteFull(ns2, "s1", 1, "", java.util.Arrays.asList("疑问"), 1);
        check("删笔记：标签与范围一并清掉（无标色则整条删）", item(ns2, "lunyu", "s1") == null);
        setNoteFull(ns2, "s2", 2, "", null, -1);
        check("用过的标签随笔记删掉后不再出现在词表", !vocab(ns2).contains("课上听来"));
        String saved = new String(Files.readAllBytes(f.toPath()), "UTF-8");
        check("自建标签落盘", saved.contains("customTags"));
    }
}

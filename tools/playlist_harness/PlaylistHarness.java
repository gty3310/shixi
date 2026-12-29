import com.ti.songdu.AiPassPlanner;
import com.ti.songdu.Playlist;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 播放列表桌面验收：顺序展开、进度派生、起播与续播步、存取、聊天提案解析。
 * 跑法见 tools/playlist_harness/run.sh。
 */
public class PlaylistHarness {
    static int pass, fail;

    static void check(String name, boolean ok) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL " + name);
        }
    }

    static final Map<Integer, Integer> ledger = new HashMap<>();
    static final Playlist.Totals TOTALS = (b, c) -> ledger.getOrDefault(c, 0);

    static void read(int chapter) {
        ledger.merge(chapter, 1, Integer::sum);
    }

    static Playlist make(int first, int last, int times, Playlist.Order order) {
        if (last < first) return null;
        List<Playlist.Item> items = new ArrayList<>();
        for (int c = first; c <= last; c++) items.add(it(c));
        return Playlist.create("id1", NAMES, items, times, order, TOTALS);
    }

    static Playlist.Item it(int chapter) {
        return new Playlist.Item("lunyu", chapter);
    }

    static final Playlist.Names NAMES = new Playlist.Names() {
        public String title(String b) {
            return b.equals("lunyu") ? "论语" : "大学";
        }

        public String unit(String b) {
            return b.equals("lunyu") ? "篇" : "章";
        }
    };

    static String order(Playlist p) {
        List<Integer> out = new ArrayList<>();
        for (int s = 0; s < p.steps(); s++) out.add(p.itemAt(s).chapter);
        return out.toString();
    }

    static int indexOf(Playlist p, int chapter) {
        for (int i = 0; i < p.size(); i++) if (p.item(i).chapter == chapter) return i;
        return -1;
    }

    /** 从点某篇起按列表播到停，返回播过的篇序；每播一篇记一遍 */
    static String run(Playlist p, int from) {
        List<Integer> played = new ArrayList<>();
        boolean skipDone = !p.finished(TOTALS);
        int step = p.startStep(indexOf(p, from), TOTALS);
        while (step >= 0 && played.size() < 100) {
            played.add(p.itemAt(step).chapter);
            read(p.itemAt(step).chapter);
            step = p.nextStep(step, skipDone, TOTALS);
        }
        return played.toString();
    }

    public static void main(String[] args) throws Exception {
        Playlist a = make(0, 2, 2, Playlist.Order.PER_CHAPTER);
        check("逐篇连读顺序", order(a).equals("[0, 0, 1, 1, 2, 2]"));
        Playlist b = make(0, 2, 2, Playlist.Order.ROUNDS);
        check("整轮循环顺序", order(b).equals("[0, 1, 2, 0, 1, 2]"));
        check("自动起名", a.name.equals("《论语》第1–3篇 ×2"));
        check("单篇起名", make(4, 4, 3, Playlist.Order.ROUNDS).name.equals("《论语》第5篇 ×3"));

        ledger.clear();
        ledger.put(0, 7); // 建列表前读过的不算进度
        Playlist p = make(0, 2, 2, Playlist.Order.PER_CHAPTER);
        check("底数之前不算", p.done(0, TOTALS) == 0 && !p.finished(TOTALS));
        check("从头播全程", run(p, 0).equals("[0, 0, 1, 1, 2, 2]"));
        check("全读完", p.finished(TOTALS));
        check("读完后重播照播", run(p, 1).equals("[1, 1, 2, 2]"));
        check("超出不超过目标", p.done(1, TOTALS) == 2);

        ledger.clear();
        Playlist r = make(0, 2, 2, Playlist.Order.ROUNDS);
        check("整轮全程", run(r, 0).equals("[0, 1, 2, 0, 1, 2]") && r.finished(TOTALS));

        ledger.clear();
        Playlist mid = make(0, 2, 1, Playlist.Order.PER_CHAPTER);
        check("点中间篇往下", run(mid, 1).equals("[1, 2]"));
        check("前面没读不算读完", !mid.finished(TOTALS));
        check("回头补第一篇，读过的跳过", run(mid, 0).equals("[0]") && mid.finished(TOTALS));

        ledger.clear();
        Playlist half = make(0, 1, 2, Playlist.Order.PER_CHAPTER);
        read(0);
        check("读了一半接着读", run(half, 0).equals("[0, 1, 1]"));

        ledger.clear();
        Playlist m = make(0, 0, 3, Playlist.Order.PER_CHAPTER);
        read(0);
        read(0);
        ledger.put(0, ledger.get(0) - 1); // 手动减一遍
        check("手动增减如实反映", m.done(0, TOTALS) == 1);
        ledger.put(0, -5);
        check("减到底数以下记 0", m.done(0, TOTALS) == 0);

        check("不在列表里", a.startStep(9, TOTALS) == -1);
        check("遍数 0 不建", make(0, 1, 0, Playlist.Order.ROUNDS) == null);
        check("遍数超限不建", make(0, 1, 100, Playlist.Order.ROUNDS) == null);
        check("倒序不建", make(3, 1, 1, Playlist.Order.ROUNDS) == null);

        ledger.clear();
        ledger.put(1, 4);
        Playlist s = make(1, 3, 2, Playlist.Order.ROUNDS);
        List<Playlist> back = Playlist.parseAll(Playlist.toJsonAll(java.util.Collections.nCopies(103, s)));
        check("存取最多 100 个", back.size() == 100);
        Playlist s2 = back.get(0);
        check("存取保真", s2.name.equals(s.name) && s2.order == s.order && s2.times == 2
                && s2.size() == 3 && s2.item(0).chapter == 1 && s2.item(2).chapter == 3 && s2.done(0, TOTALS) == 0);
        check("坏数据不炸", Playlist.parseAll("oops").isEmpty()
                && Playlist.parseAll("[{}, 1, {\"id\":\"x\"}]").isEmpty());

        ledger.clear();
        Playlist gap = Playlist.create("g", NAMES, Arrays.asList(it(7), it(8), it(5), it(8)),
                2, Playlist.Order.ROUNDS, TOTALS);
        check("不连续：按给定先后、去重", order(gap).equals("[7, 8, 5, 7, 8, 5]") && gap.size() == 3);
        check("不连续起名", gap.name.equals("《论语》第8–9、6篇 ×2"));
        check("不连续播放", run(gap, 8).equals("[8, 5, 7, 8, 5]") && !gap.finished(TOTALS));
        Playlist cross = Playlist.create("x", NAMES, Arrays.asList(it(5), new Playlist.Item("daxue", 5),
                it(7)), 1, Playlist.Order.PER_CHAPTER, TOTALS);
        check("跨书：同篇号不同书是两篇", cross.size() == 3 && cross.mixed()
                && cross.itemAt(1).bookId.equals("daxue"));
        check("跨书起名", cross.name.equals("《论语》第6篇＋《大学》第6章＋《论语》第8篇 ×1"));
        check("跨书存取", Playlist.parseAll(Playlist.toJsonAll(Arrays.asList(cross))).get(0)
                .item(1).equals(cross.item(1)));
        check("不连续存取", order(Playlist.parseAll(Playlist.toJsonAll(Arrays.asList(gap))).get(0))
                .equals(order(gap)));
        List<Playlist> old = Playlist.parseAll("[{\"id\":\"o\",\"name\":\"旧\",\"bookId\":\"lunyu\","
                + "\"first\":5,\"last\":6,\"times\":1,\"order\":\"rounds\",\"base\":[0,0]}]");
        check("读得出 1.51.0 的列表", old.size() == 1 && order(old.get(0)).equals("[5, 6]") && old.get(0).item(0).bookId.equals("lunyu"));

        planner();

        System.out.println("playlist harness: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }

    static void planner() {
        AiPassPlanner.Catalog cat = new AiPassPlanner.Catalog();
        cat.books.add(new AiPassPlanner.Book("daxue", "大学", Arrays.asList("一", "二")));
        cat.books.add(new AiPassPlanner.Book("lunyu", "论语", Arrays.asList("学而", "为政", "八佾")));
        LocalDate today = LocalDate.of(2026, 1, 2);
        String req = AiPassPlanner.buildRequestJson("读论语", today, cat, null, null);
        check("请求声明 features", req.contains("\"features\":[\"playlist\",\"playlist_ranges\"]"));

        String ok = "{\"ok\":true,\"action\":\"make_playlist\",\"reply\":\"好\",\"proposal\":{\"lists\":["
                + "{\"ranges\":[{\"bookRef\":2,\"fromChapterRef\":5,\"toChapterRef\":5},"
                + "{\"bookRef\":1,\"fromChapterRef\":1,\"toChapterRef\":2}],\"times\":2,\"order\":\"rounds\"},"
                + "{\"ranges\":[{\"bookRef\":2,\"fromChapterRef\":3,\"toChapterRef\":3}],\"times\":30,"
                + "\"order\":\"per_chapter\"}]}}";
        AiPassPlanner.Result r = AiPassPlanner.plan(ok, cat, today, (b, c, d) -> 0);
        check("提案解析：两个列表、跨书按给定先后", r.kind == AiPassPlanner.Result.Kind.PLAYLIST
                && r.playlists.size() == 2
                && r.playlists.get(0).items.equals(Arrays.asList(new Playlist.Item("lunyu", 2),
                        new Playlist.Item("daxue", 0), new Playlist.Item("daxue", 1)))
                && r.playlists.get(0).times == 2 && r.playlists.get(0).order == Playlist.Order.ROUNDS
                && r.playlists.get(1).times == 30);
        String[] bad = {
                ok.replace("\"fromChapterRef\":5", "\"fromChapterRef\":1"), // 别书的篇
                ok.replace("\"toChapterRef\":5", "\"toChapterRef\":9"),
                ok.replace("\"times\":30", "\"times\":0"), // 第二个坏，整单丢
                ok.replace("rounds", "random"),
                ok.replace("\"bookRef\":2", "\"bookRef\":7"),
        };
        for (int i = 0; i < bad.length; i++) {
            check("坏提案 " + i, AiPassPlanner.plan(bad[i], cat, today, (b, c, d) -> 0).kind
                    == AiPassPlanner.Result.Kind.INVALID);
        }
    }
}

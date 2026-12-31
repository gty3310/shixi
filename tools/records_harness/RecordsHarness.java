import com.ti.songdu.AiPassPlanner;
import com.ti.songdu.Classics;
import com.ti.songdu.CopyScope;
import com.ti.songdu.RetiredTracks;
import com.ti.songdu.Track;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * 删书留记录、群消息选行、单条音频记遍数的桌面 harness。
 *
 * 运行（仓库根目录；需要 org.json 的 jar，同其他 harness）：
 *   javac -encoding UTF-8 -cp <org.json.jar> -d <out> -sourcepath app/src/main/java \
 *     tools/records_harness/RecordsHarness.java && java -cp <out>:<org.json.jar> RecordsHarness
 */
public class RecordsHarness {

    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    static Track track(String id, String title, String uri, int base, String group, String kind) {
        Track t = new Track(id, uri, title, title, 1000, 0, base, kind);
        t.group = group;
        return t;
    }

    static final Track DAXUE = track("preset-daxue-full", "《大学》", "/presets/daxue.mp3", 0, null, Track.KIND_FILE);
    static final Track ZY = track("preset-zhongyong-full", "《中庸》", "/books/zhongyong/a.mp3", 115, null, Track.KIND_FILE);
    static final Track LY1 = track("preset-lunyu-01", "學而第一", "/books/lunyu/1.mp3", 0, "论语", Track.KIND_FILE);
    static final Track LY2 = track("preset-lunyu-02", "為政第二", "/books/lunyu/2.mp3", 0, "论语", Track.KIND_FILE);
    static final Track MINE = track("1700000000000", "清静经", "content://a/1", 7, null, Track.KIND_CONTENT);

    static String keys(List<CopyScope.Item> items) {
        StringBuilder sb = new StringBuilder();
        for (CopyScope.Item i : items) sb.append(i.key).append(i.removed ? "(删)" : "").append(' ');
        return sb.toString().trim();
    }

    static String ids(List<Track> ts) {
        StringBuilder sb = new StringBuilder();
        for (Track t : ts) sb.append(t.id).append(' ');
        return sb.toString().trim();
    }

    public static void main(String[] args) throws Exception {
        // ---- 移除存档与接回 ----
        RetiredTracks r = new RetiredTracks();
        r.retire(ZY);
        r.retire(MINE);
        r = RetiredTracks.decode(r.encode());
        check("存档往返保住偏移", r.byId(ZY.id).baseTotal == 115);
        Track again = r.revive(track(ZY.id, "《中庸》", "/books/zhongyong/a.mp3", 0, null, Track.KIND_FILE),
                new HashSet<>());
        check("重新下载接回此前已读 115", again.baseTotal == 115 && again.id.equals(ZY.id));
        check("接回后存档清掉", r.byId(ZY.id) == null);
        Track re = r.revive(track("1800000000000", "清静经.mp3", "content://a/1", 0, null, Track.KIND_CONTENT),
                new HashSet<>());
        check("同一音频再添加：沿用旧 id 和名字", re.id.equals(MINE.id) && re.title.equals("清静经")
                && re.baseTotal == 7);
        r.retire(MINE);
        Track occupied = r.revive(track("1900000000000", "x", "content://a/1", 0, null, Track.KIND_CONTENT),
                new HashSet<>(Arrays.asList(MINE.id)));
        check("旧 id 仍在列表里就不接", occupied.id.equals("1900000000000"));
        check("坏文件解成空存档", RetiredTracks.decode("{oops").entries.isEmpty());

        // ---- 群消息候选 ----
        JSONObject records = new JSONObject("{\"2026-12-20\":{"
                + "\"preset-zhongyong-full\":{\"title\":\"《中庸》\",\"count\":3},"
                + "\"preset-lunyu-02\":{\"title\":\"為政第二\",\"count\":2},"
                + "\"1600000000000\":{\"title\":\"旧音频\",\"count\":1}}}");
        List<Track> present = Arrays.asList(DAXUE, LY1, LY2);
        List<CopyScope.Item> items = CopyScope.items(present, new RetiredTracks(), records);
        check("功能之前删掉的书从记录里认回，经典在前、自加在后：" + keys(items),
                keys(items).equals("track:preset-daxue-full group:论语 track:preset-zhongyong-full(删) track:1600000000000(删)"));
        Map<String, Boolean> none = new HashMap<>();
        check("默认：删掉的经典带、删掉的自加不带",
                ids(CopyScope.selected(items, none, true))
                        .equals("preset-daxue-full preset-lunyu-01 preset-lunyu-02 preset-zhongyong-full"));

        List<CopyScope.Item> partial = CopyScope.items(Arrays.asList(DAXUE, LY1), new RetiredTracks(), records);
        check("论语只删了一篇：并回原组",
                partial.get(1).key.equals("group:论语")
                        && ids(partial.get(1).tracks).equals("preset-lunyu-01 preset-lunyu-02")
                        && !partial.get(1).removed);

        RetiredTracks kept = new RetiredTracks();
        kept.retire(ZY);
        kept.retire(MINE);
        List<CopyScope.Item> withBase = CopyScope.items(Arrays.asList(DAXUE), kept, new JSONObject());
        check("只有此前已读、没有每日记录的删书也列出：" + keys(withBase),
                keys(withBase).equals("track:preset-daxue-full track:preset-zhongyong-full(删) track:1700000000000(删)"));

        List<CopyScope.Item> mine = CopyScope.items(Arrays.asList(DAXUE, MINE), new RetiredTracks(), records);
        Map<String, Boolean> pick = new HashMap<>();
        pick.put("track:preset-zhongyong-full", false);
        pick.put("track:1600000000000", true);
        check("按勾选来",
                ids(CopyScope.selected(mine, pick, true)).equals("preset-daxue-full 1700000000000 preset-lunyu-02 1600000000000")
                        || ids(CopyScope.selected(mine, pick, true)).equals("preset-daxue-full preset-lunyu-02 1700000000000 1600000000000"));
        String off = ids(CopyScope.selected(mine, pick, false));
        check("关掉自加：一条自加的都不带：" + off, !off.contains("1700000000000") && !off.contains("1600000000000")
                && off.contains("preset-daxue-full"));
        check("归类：书库书是经典，content 音频是自加",
                CopyScope.isClassic("store-mengzi-1", "x") && !CopyScope.isClassic(MINE.id, MINE.uri));

        // ---- 单条音频记遍数与减遍数 ----
        AiPassPlanner.Catalog cat = new AiPassPlanner.Catalog();
        cat.books.add(new AiPassPlanner.Book("zhongyong", "中庸", Arrays.asList("第1节", "第2节")));
        cat.books.add(AiPassPlanner.Book.ofTrack(MINE.id, "清静经"));
        String req = AiPassPlanner.buildRequestJson("清静经减两遍", LocalDate.of(2026, 12, 31), cat,
                new ArrayList<>(), null);
        check("目录带上自加音频", req.contains("清静经") && req.contains(AiPassPlanner.TRACK_CHAPTER));
        AiPassPlanner.CurrentCounts counts = (id, idx, d) -> id.startsWith("track:") ? 1 : 4;
        AiPassPlanner.Result res = AiPassPlanner.plan("{\"ok\":true,\"action\":\"record\",\"reply\":\"\","
                + "\"proposal\":{\"ops\":[{\"bookRef\":2,\"scope\":\"book\",\"chapterRef\":null,"
                + "\"date\":\"2026-12-31\",\"mode\":\"delta\",\"value\":-2}]}}", cat,
                LocalDate.of(2026, 12, 31), counts);
        check("单条音频整本＝它自己", res.kind == AiPassPlanner.Result.Kind.OK
                && !res.ops.get(0).bookScope && res.ops.get(0).chapterIndex == 0
                && res.ops.get(0).after == 0);
        check("减过头有说明", AiPassPlanner.shortfallNote(res.ops.get(0)).contains("只记了 1 遍"));
        check("减到 0 算有变化", AiPassPlanner.changesAnything(res.ops));
        AiPassPlanner.Result zero = AiPassPlanner.plan("{\"ok\":true,\"action\":\"record\",\"reply\":\"\","
                + "\"proposal\":{\"ops\":[{\"bookRef\":1,\"scope\":\"book\",\"chapterRef\":null,"
                + "\"date\":\"2026-12-31\",\"mode\":\"delta\",\"value\":-115}]}}", cat,
                LocalDate.of(2026, 12, 31), (id, idx, d) -> 0);
        check("超过 99 的减量可解析；当天没记就什么都不变",
                zero.kind == AiPassPlanner.Result.Kind.OK && !AiPassPlanner.changesAnything(zero.ops)
                        && AiPassPlanner.shortfallNote(zero.ops.get(0)).equals("这天没有可减的遍数"));
        AiPassPlanner.Result list = AiPassPlanner.plan("{\"ok\":true,\"action\":\"make_playlist\",\"reply\":\"\","
                + "\"proposal\":{\"lists\":[{\"ranges\":[{\"bookRef\":2,\"fromChapterRef\":3,\"toChapterRef\":3}],"
                + "\"times\":2,\"order\":\"per_chapter\"}]}}", cat, LocalDate.of(2026, 12, 31), counts);
        check("单条音频不进播放列表，给一句话说明", list.kind == AiPassPlanner.Result.Kind.CLARIFY);

        // ---- 旧曲目账并入分章账 ----
        Map<String, Integer> ledger = new HashMap<>();
        ledger.put("zhongyong|0|2026-12-20", 5);
        Classics.Ledger led = (b, c, d) -> ledger.getOrDefault(b + "|" + c + "|" + d, 0);
        List<Classics.Top> tops = Classics.missing(records, new HashMap<>(), led);
        for (Classics.Top t : tops) ledger.merge(t.bookId + "|" + t.chapter + "|" + t.day, t.add, Integer::sum);
        check("同日同篇取较大者：已有 5 的不动，其余补到 3",
                ledger.get("zhongyong|0|2026-12-20") == 5 && ledger.get("zhongyong|23|2026-12-20") == 3);
        check("论语按篇补，自加音频不并", ledger.get("lunyu|1|2026-12-20") == 2 && tops.size() == 24);
        check("补过之后没有可补的", Classics.missing(records, new HashMap<>(), led).isEmpty());
        check("整本遍数写法", Classics.wholeText(48, 24).equals("2") && Classics.wholeText(12, 24).equals("0.5"));

        System.out.println("RecordsHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

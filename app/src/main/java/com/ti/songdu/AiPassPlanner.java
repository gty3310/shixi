package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * AI 记遍数的纯逻辑层（无 Android 依赖，桌面 harness 直驱，照
 * ChapterTodayEdit / ChapterStatLine 先例）：
 *
 * v2（v1.42.0，DESIGN-V2.md）：云端通道改为 strict tool calling
 * （propose_pass_action），目录只下发临时序号（bookRef 按书序 1..N、
 * chapterRef 全目录统一递增），真实 bookId/chapterIndex 不出端；响应是
 * {ok, action, reply, proposal}，本类负责序号→id 映射与第二遍校验。
 * 与函数侧 contract.ts 是同一份合同的两半：字段规则两边同改。
 *
 * 1) 组请求：用户原话＋最近上下文组成 messages（最后一条是用户这句），
 *    本地书目目录带序号下发，另带 stickyBookRef 与今日日期。
 * 2) 解响应：record → 本地再验一遍（序号必须命中目录且篇序号属于那本书、
 *    数值与日期在约束内）并换算落账预览；clarify → 反问；none → 说明；
 *    show_list → 清单卡数据；ok:false 或不合契约一律 INVALID 丢弃，
 *    绝不猜测落账。
 * 3) set（改成 N 遍）在这里换算成 delta＝目标值−现值（与 ChapterTodayEdit
 *    既有口径一致），落账仍只走 PassCounter 的增减入口。
 * 4) 确认卡的落账预览（before → after）在这里用现值算好，面板只管显示；
 *    整本口径与 PassCounter.manualStepWholeBookOn 同规：逐篇钳到 0 再求和。
 *    改数（revalue）也在这里重算，面板不自算。
 */
public final class AiPassPlanner {

    // ---------------- 目录模型（面板按本地书库填充，harness 用合成目录） ----------------

    public static final class Book {
        public final String bookId;
        public final String title;
        public final List<String> chapterTitles;
        /** 非空＝这是一条自己添加的音频（不分篇），遍数记在曲目账上 */
        public final String trackId;
        /** 能不能放进播放列表（只有分章经典能） */
        public final boolean playable;

        public Book(String bookId, String title, List<String> chapterTitles) {
            this(bookId, title, chapterTitles, null, true);
        }

        public Book(String bookId, String title, List<String> chapterTitles,
                    String trackId, boolean playable) {
            this.bookId = bookId;
            this.title = title;
            this.chapterTitles = chapterTitles;
            this.trackId = trackId;
            this.playable = playable;
        }

        /** 自己添加的单条音频：目录里当作只有一篇的书 */
        public static Book ofTrack(String trackId, String title) {
            return new Book(TRACK_PREFIX + trackId, title,
                    java.util.Collections.singletonList(TRACK_CHAPTER), trackId, false);
        }

        public int chapterCount() {
            return chapterTitles == null ? 0 : chapterTitles.size();
        }
    }

    public static final class Catalog {
        public final List<Book> books = new ArrayList<>();

        public Book find(String bookId) {
            if (bookId == null) return null;
            for (Book b : books) if (bookId.equals(b.bookId)) return b;
            return null;
        }
    }

    public static final String TRACK_PREFIX = "track:";
    /** 单条音频那唯一一篇的名字；故意不用口语里会说的「全篇／整篇」，免得云端按篇名锁错 */
    public static final String TRACK_CHAPTER = "整条音频";
    /** 一次增减的上下限 */
    public static final int DELTA_LIMIT = 999;

    /** 现值来源：某书某篇在某日的已记遍数（面板接 ChapterStatsStore，harness 接合成账）。 */
    public interface CurrentCounts {
        int chapterOn(String bookId, int chapterIndex, LocalDate date);
    }

    // ---------------- 序号映射（与函数侧 contract.ts 同一口径） ----------------

    /**
     * bookRef＝书在目录中的次序（从 1 起）；chapterRef＝全目录统一递增
     * （按书序、书内按篇序从 1 数起）。映射只由目录结构决定，组请求与
     * 解响应共用同一份，序号不落盘、不跨请求复用。
     */
    static final class RefMap {
        private final Catalog catalog;

        RefMap(Catalog catalog) {
            this.catalog = catalog;
        }

        int bookRefOf(String bookId) {
            if (catalog == null || bookId == null) return -1;
            for (int i = 0; i < catalog.books.size(); i++) {
                if (bookId.equals(catalog.books.get(i).bookId)) return i + 1;
            }
            return -1;
        }

        Book bookOfRef(int bookRef) {
            if (catalog == null || bookRef < 1 || bookRef > catalog.books.size()) return null;
            return catalog.books.get(bookRef - 1);
        }

        int chapterRefOf(String bookId, int chapterIndex) {
            if (catalog == null) return -1;
            int ref = 0;
            for (Book b : catalog.books) {
                if (b.bookId.equals(bookId)) {
                    return chapterIndex >= 0 && chapterIndex < b.chapterCount()
                            ? ref + chapterIndex + 1 : -1;
                }
                ref += b.chapterCount();
            }
            return -1;
        }

        /** chapterRef 属于 bookRef 那本书时返回篇序，否则 -1。 */
        int chapterIndexOf(int bookRef, int chapterRef) {
            Book b = bookOfRef(bookRef);
            if (b == null) return -1;
            int base = 0;
            for (Book x : catalog.books) {
                if (x == b) break;
                base += x.chapterCount();
            }
            int idx = chapterRef - base - 1;
            return idx >= 0 && idx < b.chapterCount() ? idx : -1;
        }
    }

    // ---------------- 计划结果 ----------------

    public static final class PlannedOp {
        public String bookId;
        public boolean bookScope;
        public int chapterIndex = -1;   // 单篇时有效
        public int chapterCount;         // 整本时的篇数
        public LocalDate date;
        public boolean set;              // 原 mode 是否为 set（已换算成 delta）
        public int value;                // 响应原值（delta 时即增减量，set 时即目标值）
        public int delta;                // 实际要经 PassCounter 落的增减量
        public int before;               // 单篇＝该篇当日现值；整本＝逐篇现值之和
        public int after;                // 落账后同口径的值（逐篇钳 0 后求和）
    }

    /** 「建播放列表」提案（还没建，等用户在确认卡上点确认） */
    public static final class PlannedList {
        public final List<Playlist.Item> items = new ArrayList<>(); // 可跨书，按说的先后
        public int times;
        public Playlist.Order order;
    }

    public static final class Result {
        public enum Kind {OK, CLARIFY, UNPARSABLE, LIST, PLAYLIST, INVALID}

        public Kind kind;
        public final List<PlannedOp> ops = new ArrayList<>();
        public String question;        // CLARIFY 时的反问
        public String message;         // UNPARSABLE 时的说明
        public final List<PlannedList> playlists = new ArrayList<>(); // PLAYLIST 时，至少一个
        public String listKind;        // LIST 时："book" / "chapter"
        public String listBookId;      // LIST 且 listKind=chapter 时：摆哪本书的篇目
        public String invalidReason;   // INVALID 时的内部原因（只进日志/测试，不展示原文）

        static Result invalid(String why) {
            Result r = new Result();
            r.kind = Kind.INVALID;
            r.invalidReason = why;
            return r;
        }
    }

    public static final String DEFAULT_NONE_MESSAGE =
            "这句我没听出要记哪本书哪一篇，可以像这样说：《论语》陽貨加两遍";

    // ---------------- 组请求 ----------------

    /** context 每项为 {role, text[, fb]}（fb 是面板本地的点赞/点踩，本函数只读前两元、永不外发），调用方负责只传最近 10 轮；text 是本轮用户原话。 */
    public static String buildRequestJson(String text, LocalDate today, Catalog catalog,
                                          List<String[]> context, String stickyBookId) {
        try {
            JSONObject root = new JSONObject();
            RefMap refs = new RefMap(catalog);
            JSONArray msgs = new JSONArray();
            if (context != null) {
                for (String[] turn : context) {
                    if (turn == null || turn.length < 2) continue;
                    JSONObject mo = new JSONObject();
                    mo.put("role", turn[0]);
                    mo.put("content", turn[1]);
                    msgs.put(mo);
                }
            }
            JSONObject last = new JSONObject();
            last.put("role", "user");
            last.put("content", text == null ? "" : text);
            msgs.put(last);
            root.put("messages", msgs);
            root.put("today", today.toString());
            JSONArray cat = new JSONArray();
            if (catalog != null) {
                int chapterRef = 0;
                for (int bi = 0; bi < catalog.books.size(); bi++) {
                    Book b = catalog.books.get(bi);
                    JSONObject bo = new JSONObject();
                    bo.put("bookRef", bi + 1);
                    bo.put("title", b.title);
                    JSONArray chs = new JSONArray();
                    for (int i = 0; i < b.chapterCount(); i++) {
                        chapterRef++;
                        JSONObject co = new JSONObject();
                        co.put("chapterRef", chapterRef);
                        co.put("title", b.chapterTitles.get(i));
                        chs.put(co);
                    }
                    bo.put("chapters", chs);
                    cat.put(bo);
                }
            }
            root.put("catalog", cat);
            // 声明本版认得「建播放列表」：云端只对带这一项的请求开放该动作，旧版不受影响
            root.put("features", new JSONArray().put("playlist").put("playlist_ranges"));
            int stickyRef = refs.bookRefOf(stickyBookId);
            if (stickyRef > 0) root.put("stickyBookRef", stickyRef);
            return root.toString();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- 解响应＋校验＋换算 ----------------

    public static Result plan(String responseJson, Catalog catalog, LocalDate today,
                              CurrentCounts counts) {
        if (responseJson == null) return Result.invalid("响应为空");
        final JSONObject root;
        try {
            root = new JSONObject(responseJson);
        } catch (Exception e) {
            return Result.invalid("响应不是 JSON");
        }
        if (!root.has("ok")) return Result.invalid("响应缺 ok（不是 v2 契约）");
        if (!root.optBoolean("ok", false)) {
            String reason = root.optString("reason", "");
            return Result.invalid("函数 fail-closed" + (reason.length() > 0 ? "：" + reason : ""));
        }
        String action = root.optString("action", "");
        String reply = root.optString("reply", "").trim();
        if ("clarify".equals(action)) {
            if (reply.length() == 0) return Result.invalid("clarify 缺 reply");
            Result r = new Result();
            r.kind = Result.Kind.CLARIFY;
            r.question = reply;
            return r;
        }
        if ("none".equals(action)) {
            Result r = new Result();
            r.kind = Result.Kind.UNPARSABLE;
            r.message = reply.length() > 0 ? reply : DEFAULT_NONE_MESSAGE;
            return r;
        }
        if ("show_list".equals(action)) return planList(root, catalog);
        if ("make_playlist".equals(action)) return planPlaylist(root, catalog);
        if (!"record".equals(action)) return Result.invalid("action 不认识：" + action);
        if (catalog == null) return Result.invalid("本地目录为空");
        JSONObject proposal = root.optJSONObject("proposal");
        if (proposal == null) return Result.invalid("record 缺 proposal");
        JSONArray arr = proposal.optJSONArray("ops");
        if (arr == null || arr.length() == 0) return Result.invalid("record 但 ops 为空");

        RefMap refs = new RefMap(catalog);
        Result r = new Result();
        r.kind = Result.Kind.OK;
        LocalDate earliest = today.minusDays(2);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) return Result.invalid("ops[" + i + "] 不是对象");
            PlannedOp op = new PlannedOp();
            if (!o.has("bookRef")) return Result.invalid("ops[" + i + "] 缺 bookRef");
            Book book = refs.bookOfRef(o.optInt("bookRef", -1));
            if (book == null) return Result.invalid("bookRef 不在目录：" + o.optInt("bookRef", -1));
            op.bookId = book.bookId;
            op.chapterCount = book.chapterCount();
            String scope = o.optString("scope", "");
            if (book.trackId != null && ("chapter".equals(scope) || "book".equals(scope))) {
                op.bookScope = false; // 单条音频：整本与单篇是一回事
                op.chapterIndex = 0;
            } else if ("chapter".equals(scope)) {
                op.bookScope = false;
                if (!o.has("chapterRef") || o.isNull("chapterRef")) {
                    return Result.invalid("单篇缺 chapterRef");
                }
                int chapterRef = o.optInt("chapterRef", -1);
                op.chapterIndex = refs.chapterIndexOf(o.optInt("bookRef", -1), chapterRef);
                if (op.chapterIndex < 0) {
                    return Result.invalid("chapterRef 不属于该书：" + chapterRef);
                }
            } else if ("book".equals(scope)) {
                op.bookScope = true;
                if (o.has("chapterRef") && !o.isNull("chapterRef")) {
                    return Result.invalid("整本不许带 chapterRef");
                }
            } else {
                return Result.invalid("scope 不认识：" + scope);
            }
            String mode = o.optString("mode", "");
            if (!"delta".equals(mode) && !"set".equals(mode)) {
                return Result.invalid("mode 不认识：" + mode);
            }
            op.set = "set".equals(mode);
            if (op.set && op.bookScope) return Result.invalid("整本不许 set");
            if (!o.has("value")) return Result.invalid("缺 value");
            op.value = o.optInt("value", 0);
            if (!valueInRange(op)) return Result.invalid("value 越界：" + op.value);
            String ds = o.optString("date", "");
            try {
                op.date = LocalDate.parse(ds);
            } catch (Exception e) {
                return Result.invalid("date 不合法：" + ds);
            }
            if (op.date.isAfter(today) || op.date.isBefore(earliest)) {
                return Result.invalid("date 超出今日起三天：" + ds);
            }
            fillPreview(op, counts);
            r.ops.add(op);
        }
        return r;
    }

    private static Result planList(JSONObject root, Catalog catalog) {
        JSONObject proposal = root.optJSONObject("proposal");
        if (proposal == null) return Result.invalid("show_list 缺 proposal");
        String kind = proposal.optString("listKind", "");
        if ("book".equals(kind)) {
            Result r = new Result();
            r.kind = Result.Kind.LIST;
            r.listKind = "book";
            return r;
        }
        if (!"chapter".equals(kind)) return Result.invalid("listKind 不认识：" + kind);
        if (catalog == null) return Result.invalid("本地目录为空");
        if (!proposal.has("bookRef") || proposal.isNull("bookRef")) {
            return Result.invalid("chapter 清单缺 bookRef");
        }
        Book book = new RefMap(catalog).bookOfRef(proposal.optInt("bookRef", -1));
        if (book == null) return Result.invalid("清单 bookRef 不在目录");
        Result r = new Result();
        r.kind = Result.Kind.LIST;
        r.listKind = "chapter";
        r.listBookId = book.bookId;
        return r;
    }

    private static final int MAX_LISTS_PER_TURN = 20;

    /** 一次可以提几个列表；任一个不合法整单丢弃 */
    private static Result planPlaylist(JSONObject root, Catalog catalog) {
        if (catalog == null) return Result.invalid("本地目录为空");
        JSONObject proposal = root.optJSONObject("proposal");
        JSONArray lists = proposal == null ? null : proposal.optJSONArray("lists");
        if (lists == null || lists.length() == 0 || lists.length() > MAX_LISTS_PER_TURN) {
            return Result.invalid("make_playlist 缺 lists 或个数越界");
        }
        Result r = new Result();
        r.kind = Result.Kind.PLAYLIST;
        RefMap refs = new RefMap(catalog);
        for (int n = 0; n < lists.length(); n++) {
            JSONObject p = lists.optJSONObject(n);
            if (p == null) return Result.invalid("lists[" + n + "] 不是对象");
            PlannedList out = new PlannedList();
            JSONArray ranges = p.optJSONArray("ranges");
            if (ranges == null || ranges.length() == 0) return Result.invalid("列表缺 ranges");
            java.util.LinkedHashSet<Playlist.Item> picked = new java.util.LinkedHashSet<>();
            for (int i = 0; i < ranges.length(); i++) {
                JSONObject g = ranges.optJSONObject(i);
                if (g == null) return Result.invalid("ranges[" + i + "] 不是对象");
                int bookRef = g.optInt("bookRef", -1);
                Book book = refs.bookOfRef(bookRef);
                if (book == null) return Result.invalid("列表 bookRef 不在目录");
                if (!book.playable) {
                    Result no = new Result();
                    no.kind = Result.Kind.CLARIFY;
                    no.question = "《" + book.title + "》还不能放进播放列表，目前只有经典书目能建列表。";
                    return no;
                }
                int from = refs.chapterIndexOf(bookRef, g.optInt("fromChapterRef", -1));
                int to = refs.chapterIndexOf(bookRef, g.optInt("toChapterRef", -1));
                if (from < 0 || to < from) return Result.invalid("列表起止篇不合法");
                for (int c = from; c <= to; c++) picked.add(new Playlist.Item(book.bookId, c));
            }
            if (picked.size() > Playlist.MAX_ITEMS) return Result.invalid("列表篇数越界");
            out.items.addAll(picked);
            out.times = p.optInt("times", 0);
            if (out.times < 1 || out.times > Playlist.MAX_TIMES) return Result.invalid("列表遍数越界");
            out.order = Playlist.Order.fromWire(p.optString("order", ""));
            if (out.order == null) return Result.invalid("列表顺序不认识");
            r.playlists.add(out);
        }
        return r;
    }

    private static boolean valueInRange(PlannedOp op) {
        if (op.set) return op.value >= 0 && op.value <= 999;
        return op.value != 0 && op.value >= -DELTA_LIMIT && op.value <= DELTA_LIMIT;
    }

    /** 现值与落账预览（before/after/delta），record 与改数共用同一口径。 */
    private static void fillPreview(PlannedOp op, CurrentCounts counts) {
        if (op.bookScope) {
            int before = 0, after = 0;
            for (int c = 0; c < op.chapterCount; c++) {
                int cur = counts.chapterOn(op.bookId, c, op.date);
                before += cur;
                after += Math.max(0, cur + op.value);
            }
            op.before = before;
            op.after = after;
            op.delta = op.value;
        } else {
            int cur = counts.chapterOn(op.bookId, op.chapterIndex, op.date);
            op.before = cur;
            if (op.set) {
                op.delta = op.value - cur;
                op.after = op.value;
            } else {
                op.delta = op.value;
                op.after = Math.max(0, cur + op.value);
            }
        }
    }

    /**
     * 减得比记着的多时的说明（下限 0，只能减到 0）；不涉及则返回空串。
     * 记账只动指定那一天，别的日子不动。
     */
    public static String shortfallNote(PlannedOp op) {
        if (op == null || op.set || op.value >= 0) return "";
        int wanted = -op.value * (op.bookScope ? op.chapterCount : 1);
        int got = op.before - op.after;
        if (got >= wanted) return "";
        if (got == 0) return "这天没有可减的遍数";
        return op.bookScope ? "有的篇这天记得不够，只减到 0"
                : "这天只记了 " + op.before + " 遍，最多减到 0";
    }

    /** 这批操作落下去会不会有任何变化 */
    public static boolean changesAnything(List<PlannedOp> ops) {
        for (PlannedOp op : ops) if (op.after != op.before) return true;
        return false;
    }

    /**
     * 确认卡改数：把 op 的值改为 newValue 并按同一口径重算 delta/after。
     * set 时 newValue 是目标值（0..999）；delta 时是带符号增减（非零 -999..999）。
     * 不合法返回 false 且不动 op。
     */
    public static boolean revalue(PlannedOp op, int newValue, CurrentCounts counts) {
        if (op == null || counts == null) return false;
        int old = op.value;
        op.value = newValue;
        if (!valueInRange(op)) {
            op.value = old;
            return false;
        }
        fillPreview(op, counts);
        return true;
    }

    private AiPassPlanner() {
    }
}

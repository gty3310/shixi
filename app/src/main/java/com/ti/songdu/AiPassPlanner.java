package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * v1.39.0 AI 记遍数的纯逻辑层（无 Android 依赖，桌面 harness 直驱，照
 * ChapterTodayEdit / ChapterStatLine 先例）：
 *
 * 1) 组请求：把用户原话、今日日期、本地书目目录、最近上下文、粘性书
 *    拼成 xiange-chat 的请求 JSON（契约见 docs/ai-chat-bubble/DESIGN.md §3）。
 * 2) 解响应：函数返回三态（ok / clarify / unparsable）→ 本地再验一遍
 *    （书/篇必须命中目录、数值与日期在约束内，见 §3 字段约束），不合
 *    一律 INVALID 丢弃，绝不猜测落账。
 * 3) set（改成 N 遍）在这里换算成 delta＝目标值−现值（与 ChapterTodayEdit
 *    既有口径一致），落账仍只走 PassCounter 的增减入口。
 * 4) 确认卡的落账预览（before → after）在这里用现值算好，面板只管显示；
 *    整本口径与 PassCounter.manualStepWholeBookOn 同规：逐篇钳到 0 再求和。
 */
public final class AiPassPlanner {

    // ---------------- 目录模型（面板按本地书库填充，harness 用合成目录） ----------------

    public static final class Book {
        public final String bookId;
        public final String title;
        public final List<String> chapterTitles;

        public Book(String bookId, String title, List<String> chapterTitles) {
            this.bookId = bookId;
            this.title = title;
            this.chapterTitles = chapterTitles;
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

    /** 现值来源：某书某篇在某日的已记遍数（面板接 ChapterStatsStore，harness 接合成账）。 */
    public interface CurrentCounts {
        int chapterOn(String bookId, int chapterIndex, LocalDate date);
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

    public static final class Result {
        public enum Kind {OK, CLARIFY, UNPARSABLE, INVALID}

        public Kind kind;
        public final List<PlannedOp> ops = new ArrayList<>();
        public String question;        // CLARIFY 时的反问
        public String message;         // UNPARSABLE 时的说明
        public String invalidReason;   // INVALID 时的内部原因（只进日志/测试，不展示原文）

        static Result invalid(String why) {
            Result r = new Result();
            r.kind = Kind.INVALID;
            r.invalidReason = why;
            return r;
        }
    }

    // ---------------- 组请求 ----------------

    /** context 每项为 {role, text}，调用方负责只传最近 10 轮。 */
    public static String buildRequestJson(String text, LocalDate today, Catalog catalog,
                                          List<String[]> context, String stickyBookId) {
        try {
            JSONObject root = new JSONObject();
            root.put("text", text == null ? "" : text);
            root.put("today", today.toString());
            JSONArray cat = new JSONArray();
            if (catalog != null) {
                for (Book b : catalog.books) {
                    JSONObject bo = new JSONObject();
                    bo.put("bookId", b.bookId);
                    bo.put("title", b.title);
                    JSONArray chs = new JSONArray();
                    for (int i = 0; i < b.chapterCount(); i++) {
                        JSONObject co = new JSONObject();
                        co.put("index", i);
                        co.put("title", b.chapterTitles.get(i));
                        chs.put(co);
                    }
                    bo.put("chapters", chs);
                    cat.put(bo);
                }
            }
            root.put("catalog", cat);
            JSONArray ctx = new JSONArray();
            if (context != null) {
                for (String[] turn : context) {
                    if (turn == null || turn.length < 2) continue;
                    JSONObject to = new JSONObject();
                    to.put("role", turn[0]);
                    to.put("text", turn[1]);
                    ctx.put(to);
                }
            }
            root.put("context", ctx);
            if (stickyBookId != null && stickyBookId.length() > 0) {
                root.put("stickyBookId", stickyBookId);
            }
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
        String status = root.optString("status", "");
        if ("clarify".equals(status)) {
            String q = root.optString("question", "").trim();
            if (q.length() == 0) return Result.invalid("clarify 缺 question");
            Result r = new Result();
            r.kind = Result.Kind.CLARIFY;
            r.question = q;
            return r;
        }
        if ("unparsable".equals(status)) {
            Result r = new Result();
            r.kind = Result.Kind.UNPARSABLE;
            r.message = root.optString("message", "");
            return r;
        }
        if (!"ok".equals(status)) return Result.invalid("status 不认识：" + status);
        if (catalog == null) return Result.invalid("本地目录为空");
        JSONArray arr = root.optJSONArray("ops");
        if (arr == null || arr.length() == 0) return Result.invalid("ok 但 ops 为空");

        Result r = new Result();
        r.kind = Result.Kind.OK;
        LocalDate earliest = today.minusDays(2);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) return Result.invalid("ops[" + i + "] 不是对象");
            PlannedOp op = new PlannedOp();
            op.bookId = o.optString("bookId", "");
            Book book = catalog.find(op.bookId);
            if (book == null) return Result.invalid("bookId 不在目录：" + op.bookId);
            op.chapterCount = book.chapterCount();
            String scope = o.optString("scope", "");
            if ("chapter".equals(scope)) {
                op.bookScope = false;
                if (!o.has("chapterIndex")) return Result.invalid("单篇缺 chapterIndex");
                op.chapterIndex = o.optInt("chapterIndex", -1);
                if (op.chapterIndex < 0 || op.chapterIndex >= book.chapterCount()) {
                    return Result.invalid("chapterIndex 越界：" + op.chapterIndex);
                }
            } else if ("book".equals(scope)) {
                op.bookScope = true;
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
            if (op.set) {
                if (op.value < 0 || op.value > 999) return Result.invalid("set 越界：" + op.value);
            } else {
                if (op.value == 0 || op.value < -99 || op.value > 999) {
                    return Result.invalid("delta 越界：" + op.value);
                }
            }
            String ds = o.optString("date", "");
            try {
                op.date = LocalDate.parse(ds);
            } catch (Exception e) {
                return Result.invalid("date 不合法：" + ds);
            }
            if (op.date.isAfter(today) || op.date.isBefore(earliest)) {
                return Result.invalid("date 超出今日起三天：" + ds);
            }
            // 现值与预览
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
            r.ops.add(op);
        }
        return r;
    }

    private AiPassPlanner() {
    }
}

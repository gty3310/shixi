import com.ti.songdu.AiPassPlanner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.39.0 AI 记遍数解析/落账映射桌面 harness：直接驱动 App 的 AiPassPlanner 本体。
 *
 * 覆盖 DESIGN.md §5 样例表的 App 侧一半（ok 例的 ops 与应调的 PassCounter
 * 入口/参数逐条对位、set→delta 换算、整本逐篇钳 0 预览）＋三态透传＋
 * §3 字段约束的非法响应反例（整单 INVALID 丢弃）＋请求组装。
 * today 固定 2026-12-03。合成账：陽貨今日 3 遍、昨日 2 遍；大学第 1 节今日 1 遍。
 *
 * 运行：javac -encoding UTF-8 -cp tools/model_harness/lib/json-20231013.jar \
 *       -d <out> -sourcepath app/src/main/java \
 *       tools/ai_chat_harness/AiPassPlannerHarness.java \
 *       && java -cp <out>:tools/model_harness/lib/json-20231013.jar AiPassPlannerHarness
 */
public class AiPassPlannerHarness {

    static int passed = 0, failed = 0;
    static final LocalDate TODAY = LocalDate.of(2026, 12, 3);

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    static void checkEq(String name, Object expected, Object got) {
        boolean ok = expected == null ? got == null : expected.equals(got);
        if (ok) { passed++; System.out.println("  PASS " + name + " -> " + got); }
        else { failed++; System.out.println("  FAIL " + name + " (expected " + expected + ", got " + got + ")"); }
    }

    // ---------- 合成目录与合成账 ----------
    static AiPassPlanner.Catalog catalog() {
        AiPassPlanner.Catalog c = new AiPassPlanner.Catalog();
        List<String> dx = new ArrayList<>();
        for (int i = 1; i <= 12; i++) dx.add("第" + i + "节");
        c.books.add(new AiPassPlanner.Book("daxue", "大学", dx));
        List<String> zy = new ArrayList<>();
        for (int i = 1; i <= 24; i++) zy.add("第" + i + "节");
        c.books.add(new AiPassPlanner.Book("zhongyong", "中庸", zy));
        c.books.add(new AiPassPlanner.Book("lunyu", "论语", Arrays.asList(
                "学而", "为政", "八佾", "里仁", "公冶长", "雍也", "述而", "泰伯", "子罕", "乡党",
                "先进", "颜渊", "子路", "宪问", "卫灵公", "季氏", "陽貨", "微子", "子张", "尧曰")));
        return c;
    }

    static final Map<String, Integer> LEDGER = new HashMap<>();
    static {
        LEDGER.put("lunyu|16|2026-12-03", 3);
        LEDGER.put("lunyu|16|2026-12-02", 2);
        LEDGER.put("daxue|0|2026-12-03", 1);
    }

    static final AiPassPlanner.CurrentCounts COUNTS =
            (bookId, idx, date) -> LEDGER.getOrDefault(bookId + "|" + idx + "|" + date, 0);

    static AiPassPlanner.Result plan(String json) {
        return AiPassPlanner.plan(json, catalog(), TODAY, COUNTS);
    }

    /** 落账映射的期望串：与 AiChatPanel.applyOps 的调用口径逐字对位。 */
    static String entry(AiPassPlanner.PlannedOp op) {
        if (op.bookScope) {
            return "manualStepWholeBookOn(" + op.bookId + "," + op.chapterCount + ","
                    + op.date + "," + op.delta + ")";
        }
        return "manualAdjustChapter(" + op.bookId + "," + op.chapterIndex + ","
                + op.date + "," + op.delta + ")";
    }

    static String op(String bookId, String scope, Integer idx, String date, String mode, int value) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"bookId\":\"").append(bookId).append("\",\"scope\":\"").append(scope).append("\"");
        if (idx != null) sb.append(",\"chapterIndex\":").append(idx);
        sb.append(",\"date\":\"").append(date).append("\",\"mode\":\"").append(mode)
                .append("\",\"value\":").append(value).append("}");
        return sb.toString();
    }

    static String ok(String... ops) {
        return "{\"status\":\"ok\",\"ops\":[" + String.join(",", ops) + "]}";
    }

    public static void main(String[] args) throws Exception {
        // ---------- 请求组装 ----------
        List<String[]> ctx = new ArrayList<>();
        ctx.add(new String[]{"user", "陽貨读了两遍"});
        ctx.add(new String[]{"assistant", "已解析出 1 条记账操作，请核对确认卡"});
        String req = AiPassPlanner.buildRequestJson(
                "它再加一遍", TODAY, catalog(), ctx, "lunyu");
        JSONObject rj = new JSONObject(req);
        checkEq("请求 text", "它再加一遍", rj.getString("text"));
        checkEq("请求 today", "2026-12-03", rj.getString("today"));
        checkEq("请求 stickyBookId", "lunyu", rj.getString("stickyBookId"));
        checkEq("请求 catalog 书数", 3, rj.getJSONArray("catalog").length());
        JSONObject lunyu = rj.getJSONArray("catalog").getJSONObject(2);
        checkEq("请求 lunyu 篇数", 20, lunyu.getJSONArray("chapters").length());
        checkEq("请求 lunyu 第17篇名", "陽貨",
                lunyu.getJSONArray("chapters").getJSONObject(16).getString("title"));
        checkEq("请求 context 轮数", 2, rj.getJSONArray("context").length());

        // ---------- §5 ok 例 ----------
        AiPassPlanner.Result r1 = plan(ok(op("daxue", "book", null, "2026-12-03", "delta", 3)));
        check("样例1 整本大学 +3 状态", r1.kind == AiPassPlanner.Result.Kind.OK);
        checkEq("样例1 落账入口", "manualStepWholeBookOn(daxue,12,2026-12-03,3)", entry(r1.ops.get(0)));

        AiPassPlanner.Result r2 = plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "delta", -1)));
        checkEq("样例2 陽貨 −1 落账入口", "manualAdjustChapter(lunyu,16,2026-12-03,-1)", entry(r2.ops.get(0)));
        checkEq("样例2 预览 before", 3, r2.ops.get(0).before);
        checkEq("样例2 预览 after", 2, r2.ops.get(0).after);

        AiPassPlanner.Result r5 = plan(ok(op("zhongyong", "book", null, "2026-12-02", "delta", 1)));
        checkEq("样例5 中庸昨日整本 +1", "manualStepWholeBookOn(zhongyong,24,2026-12-02,1)", entry(r5.ops.get(0)));

        AiPassPlanner.Result r7 = plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "set", 5)));
        check("样例7 set 标记", r7.ops.get(0).set);
        checkEq("样例7 set→delta 换算（5−现值3）", 2, r7.ops.get(0).delta);
        checkEq("样例7 预览 after＝目标值", 5, r7.ops.get(0).after);
        checkEq("样例7 落账入口走增减", "manualAdjustChapter(lunyu,16,2026-12-03,2)", entry(r7.ops.get(0)));

        AiPassPlanner.Result r8 = plan(ok(op("lunyu", "chapter", 16, "2026-12-02", "delta", -1)));
        checkEq("样例8 昨日多记 −1 预览（2→1）", 1, r8.ops.get(0).after);

        AiPassPlanner.Result r9 = plan(ok(
                op("daxue", "book", null, "2026-12-03", "delta", 2),
                op("zhongyong", "book", null, "2026-12-03", "delta", 1)));
        checkEq("样例9 一句两事 op 数", 2, r9.ops.size());

        AiPassPlanner.Result r18 = plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "delta", 21)));
        checkEq("样例18 中文数字二十一 → delta 21", 21, r18.ops.get(0).delta);

        // 整本预览逐篇钳 0：大学只有第 1 节今日 1 遍，整本 −1 → before 1、after 0
        AiPassPlanner.Result rb = plan(ok(op("daxue", "book", null, "2026-12-03", "delta", -1)));
        checkEq("整本预览 before＝逐篇和", 1, rb.ops.get(0).before);
        checkEq("整本预览 after＝逐篇钳0后和", 0, rb.ops.get(0).after);

        // 单篇 delta 预览钳 0：陽貨今日 3 遍，−5 → after 0，delta 原样交给账本钳
        AiPassPlanner.Result rc = plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "delta", -5)));
        checkEq("单篇预览 after 钳 0", 0, rc.ops.get(0).after);
        checkEq("单篇 delta 不预钳", -5, rc.ops.get(0).delta);

        // 日期下界：前天（today−2）合法
        AiPassPlanner.Result rd = plan(ok(op("lunyu", "chapter", 0, "2026-12-01", "delta", 1)));
        check("前天日期合法", rd.kind == AiPassPlanner.Result.Kind.OK);

        // ---------- 三态透传 ----------
        AiPassPlanner.Result rq = plan("{\"status\":\"clarify\",\"question\":\"你说的第 17 篇，是《论语》的陽貨篇吗？\"}");
        check("clarify 状态透传", rq.kind == AiPassPlanner.Result.Kind.CLARIFY);
        checkEq("clarify 问题原文", "你说的第 17 篇，是《论语》的陽貨篇吗？", rq.question);

        AiPassPlanner.Result ru = plan("{\"status\":\"unparsable\",\"message\":\"这句我没听懂\"}");
        check("unparsable 状态透传", ru.kind == AiPassPlanner.Result.Kind.UNPARSABLE);
        checkEq("unparsable 说明原文", "这句我没听懂", ru.message);

        // ---------- 非法响应反例（整单 INVALID） ----------
        check("反例 非 JSON", plan("not json").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 缺 status", plan("{\"ops\":[]}").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 ok 但 ops 空", plan("{\"status\":\"ok\",\"ops\":[]}").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 bookId 不在目录", plan(ok(op("shiji", "book", null, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 chapterIndex 越界", plan(ok(op("lunyu", "chapter", 20, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 单篇缺 chapterIndex", plan(ok(op("lunyu", "chapter", null, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 整本 set", plan(ok(op("daxue", "book", null, "2026-12-03", "set", 3))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 delta 为 0", plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "delta", 0))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 delta 超 999", plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "delta", 1000))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 delta 低于 −99", plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "delta", -100))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 set 超 999", plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "set", 1000))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 set 负数", plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "set", -1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 日期在未来", plan(ok(op("lunyu", "chapter", 16, "2026-12-04", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 日期早于前天", plan(ok(op("lunyu", "chapter", 16, "2026-11-30", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 日期非 ISO", plan(ok(op("lunyu", "chapter", 16, "昨天", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 mode 不认识", plan(ok(op("lunyu", "chapter", 16, "2026-12-03", "add", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 scope 不认识", plan(ok(op("lunyu", "all", null, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 clarify 缺 question", plan("{\"status\":\"clarify\"}").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 多 op 一条坏整单丢", plan(ok(
                op("daxue", "book", null, "2026-12-03", "delta", 2),
                op("lunyu", "chapter", 99, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);

        System.out.println();
        System.out.println("AiPassPlannerHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

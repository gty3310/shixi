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
 * AI 记遍数解析/落账映射桌面 harness：直接驱动 App 的 AiPassPlanner 本体。
 *
 * v2（v1.42.0）：契约改为 tool calling 形态——请求是 messages＋带临时序号
 * （bookRef/chapterRef）的 catalog，响应是 {ok, action, reply, proposal}。
 * 覆盖：请求组装（序号分配：大學 bookRef=1 篇 1..12、中庸 2 篇 13..36、
 * 論語 3 篇 37..56，陽貨＝chapterRef 53）、record 的 ops 与应调的
 * PassCounter 入口/参数逐条对位、set→delta 换算、整本逐篇钳 0 预览、
 * clarify/none/show_list 透传、ok:false 与不合契约响应的整单 INVALID、
 * 确认卡改数 revalue 重算。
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

    // ---------- v2 响应组装 ----------
    static String op(int bookRef, String scope, Integer chapterRef, String date, String mode, int value) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"bookRef\":").append(bookRef).append(",\"scope\":\"").append(scope).append("\"");
        sb.append(",\"chapterRef\":").append(chapterRef == null ? "null" : chapterRef);
        sb.append(",\"date\":\"").append(date).append("\",\"mode\":\"").append(mode)
                .append("\",\"value\":").append(value).append("}");
        return sb.toString();
    }

    static String resp(String action, String reply, String proposal) {
        return "{\"ok\":true,\"model\":\"test\",\"action\":\"" + action + "\",\"reply\":\""
                + reply + "\",\"proposal\":" + (proposal == null ? "null" : proposal) + ",\"attempts\":1}";
    }

    static String record(String... ops) {
        return resp("record", "好", "{\"ops\":[" + String.join(",", ops) + "]}");
    }

    public static void main(String[] args) throws Exception {
        // ---------- 请求组装 ----------
        List<String[]> ctx = new ArrayList<>();
        ctx.add(new String[]{"user", "陽貨读了两遍"});
        ctx.add(new String[]{"assistant", "已解析出 1 条记账操作，请核对确认卡"});
        String req = AiPassPlanner.buildRequestJson(
                "它再加一遍", TODAY, catalog(), ctx, "lunyu");
        JSONObject rj = new JSONObject(req);
        JSONArray msgs = rj.getJSONArray("messages");
        checkEq("请求 messages 轮数（上下文2＋本句1）", 3, msgs.length());
        checkEq("请求 messages 末条是本句", "它再加一遍", msgs.getJSONObject(2).getString("content"));
        checkEq("请求 messages 末条 role", "user", msgs.getJSONObject(2).getString("role"));
        checkEq("请求 today", "2026-12-03", rj.getString("today"));
        checkEq("请求 stickyBookRef（論語第3本）", 3, rj.getInt("stickyBookRef"));
        checkEq("请求 catalog 书数", 3, rj.getJSONArray("catalog").length());
        JSONObject lunyu = rj.getJSONArray("catalog").getJSONObject(2);
        checkEq("请求 lunyu bookRef", 3, lunyu.getInt("bookRef"));
        checkEq("请求 lunyu 篇数", 20, lunyu.getJSONArray("chapters").length());
        JSONObject yanghuo = lunyu.getJSONArray("chapters").getJSONObject(16);
        checkEq("请求 陽貨 chapterRef（12＋24＋17）", 53, yanghuo.getInt("chapterRef"));
        checkEq("请求 陽貨篇名", "陽貨", yanghuo.getString("title"));
        JSONObject daxue = rj.getJSONArray("catalog").getJSONObject(0);
        checkEq("请求 大学首篇 chapterRef", 1,
                daxue.getJSONArray("chapters").getJSONObject(0).getInt("chapterRef"));
        // 无 sticky 时不下发该字段
        String req2 = AiPassPlanner.buildRequestJson("x", TODAY, catalog(), null, null);
        check("请求 无 sticky 不带 stickyBookRef", !new JSONObject(req2).has("stickyBookRef"));

        // ---------- record 例（v1 §5 样例的 v2 形态） ----------
        AiPassPlanner.Result r1 = plan(record(op(1, "book", null, "2026-12-03", "delta", 3)));
        check("样例1 整本大学 +3 状态", r1.kind == AiPassPlanner.Result.Kind.OK);
        checkEq("样例1 落账入口", "manualStepWholeBookOn(daxue,12,2026-12-03,3)", entry(r1.ops.get(0)));

        AiPassPlanner.Result r2 = plan(record(op(3, "chapter", 53, "2026-12-03", "delta", -1)));
        checkEq("样例2 陽貨 −1 落账入口", "manualAdjustChapter(lunyu,16,2026-12-03,-1)", entry(r2.ops.get(0)));
        checkEq("样例2 预览 before", 3, r2.ops.get(0).before);
        checkEq("样例2 预览 after", 2, r2.ops.get(0).after);

        AiPassPlanner.Result r5 = plan(record(op(2, "book", null, "2026-12-02", "delta", 1)));
        checkEq("样例5 中庸昨日整本 +1", "manualStepWholeBookOn(zhongyong,24,2026-12-02,1)", entry(r5.ops.get(0)));

        AiPassPlanner.Result r7 = plan(record(op(3, "chapter", 53, "2026-12-03", "set", 5)));
        check("样例7 set 标记", r7.ops.get(0).set);
        checkEq("样例7 set→delta 换算（5−现值3）", 2, r7.ops.get(0).delta);
        checkEq("样例7 预览 after＝目标值", 5, r7.ops.get(0).after);
        checkEq("样例7 落账入口走增减", "manualAdjustChapter(lunyu,16,2026-12-03,2)", entry(r7.ops.get(0)));

        AiPassPlanner.Result r8 = plan(record(op(3, "chapter", 53, "2026-12-02", "delta", -1)));
        checkEq("样例8 昨日多记 −1 预览（2→1）", 1, r8.ops.get(0).after);

        AiPassPlanner.Result r9 = plan(record(
                op(1, "book", null, "2026-12-03", "delta", 2),
                op(2, "book", null, "2026-12-03", "delta", 1)));
        checkEq("样例9 一句两事 op 数", 2, r9.ops.size());

        // 整本预览逐篇钳 0：大学只有第 1 节今日 1 遍，整本 −1 → before 1、after 0
        AiPassPlanner.Result rb = plan(record(op(1, "book", null, "2026-12-03", "delta", -1)));
        checkEq("整本预览 before＝逐篇和", 1, rb.ops.get(0).before);
        checkEq("整本预览 after＝逐篇钳0后和", 0, rb.ops.get(0).after);

        // 单篇 delta 预览钳 0：陽貨今日 3 遍，−5 → after 0，delta 原样交给账本钳
        AiPassPlanner.Result rc = plan(record(op(3, "chapter", 53, "2026-12-03", "delta", -5)));
        checkEq("单篇预览 after 钳 0", 0, rc.ops.get(0).after);
        checkEq("单篇 delta 不预钳", -5, rc.ops.get(0).delta);

        // 日期下界：前天（today−2）合法
        AiPassPlanner.Result rd = plan(record(op(3, "chapter", 37, "2026-12-01", "delta", 1)));
        check("前天日期合法", rd.kind == AiPassPlanner.Result.Kind.OK);
        checkEq("chapterRef 37 映射回學而（idx 0）", 0, rd.ops.get(0).chapterIndex);

        // ---------- clarify / none / show_list 透传 ----------
        AiPassPlanner.Result rq = plan(resp("clarify", "你读的是哪本书哪一篇？", null));
        check("clarify 状态透传", rq.kind == AiPassPlanner.Result.Kind.CLARIFY);
        checkEq("clarify 问题原文", "你读的是哪本书哪一篇？", rq.question);

        AiPassPlanner.Result rn = plan(resp("none", "这里是记遍数的地方", null));
        check("none → UNPARSABLE 透传", rn.kind == AiPassPlanner.Result.Kind.UNPARSABLE);
        checkEq("none 说明原文", "这里是记遍数的地方", rn.message);
        AiPassPlanner.Result rn2 = plan(resp("none", "", null));
        checkEq("none 空 reply 用兜底说明", AiPassPlanner.DEFAULT_NONE_MESSAGE, rn2.message);

        AiPassPlanner.Result rl1 = plan(resp("show_list", "你看一下是哪一本", "{\"listKind\":\"book\",\"bookRef\":null}"));
        check("show_list book 状态", rl1.kind == AiPassPlanner.Result.Kind.LIST);
        checkEq("show_list book listKind", "book", rl1.listKind);
        AiPassPlanner.Result rl2 = plan(resp("show_list", "是哪一篇？", "{\"listKind\":\"chapter\",\"bookRef\":3}"));
        check("show_list chapter 状态", rl2.kind == AiPassPlanner.Result.Kind.LIST);
        checkEq("show_list chapter 映射回 bookId", "lunyu", rl2.listBookId);

        // ---------- 改数 revalue ----------
        AiPassPlanner.PlannedOp opDelta = plan(record(op(3, "chapter", 53, "2026-12-03", "delta", 2))).ops.get(0);
        check("revalue delta 2→−1 合法", AiPassPlanner.revalue(opDelta, -1, COUNTS));
        checkEq("revalue delta 后值", -1, opDelta.value);
        checkEq("revalue delta 预览 after（3−1）", 2, opDelta.after);
        check("revalue delta 改 0 不合法", !AiPassPlanner.revalue(opDelta, 0, COUNTS));
        checkEq("revalue 不合法时原值不动", -1, opDelta.value);
        AiPassPlanner.PlannedOp opSet = plan(record(op(3, "chapter", 53, "2026-12-03", "set", 5))).ops.get(0);
        check("revalue set 5→7 合法", AiPassPlanner.revalue(opSet, 7, COUNTS));
        checkEq("revalue set 目标值", 7, opSet.value);
        checkEq("revalue set delta 重算（7−现值3）", 4, opSet.delta);
        check("revalue set 改 −1 不合法", !AiPassPlanner.revalue(opSet, -1, COUNTS));
        AiPassPlanner.PlannedOp opBook = plan(record(op(1, "book", null, "2026-12-03", "delta", 2))).ops.get(0);
        check("revalue 整本 delta 2→−1 合法", AiPassPlanner.revalue(opBook, -1, COUNTS));
        checkEq("revalue 整本预览 after（逐篇钳0）", 0, opBook.after);

        // ---------- 非法响应反例（整单 INVALID） ----------
        check("反例 非 JSON", plan("not json").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 v1 三态形态（缺 ok）", plan("{\"status\":\"ok\",\"ops\":[]}").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 ok:false fail-closed", plan("{\"ok\":false,\"reason\":\"validation_failed\",\"errors\":[\"x\"],\"attempts\":4}").kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 action 不认识", plan(resp("explode", "", null)).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 record 缺 proposal", plan(resp("record", "", null)).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 record ops 空", plan(record()).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 bookRef 不在目录", plan(record(op(9, "book", null, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 chapterRef 属于别的书", plan(record(op(1, "chapter", 53, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 chapterRef 越界", plan(record(op(3, "chapter", 99, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 单篇 chapterRef 为 null", plan(record(op(3, "chapter", null, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 整本带 chapterRef", plan(record(op(1, "book", 5, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 整本 set", plan(record(op(1, "book", null, "2026-12-03", "set", 3))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 delta 为 0", plan(record(op(3, "chapter", 53, "2026-12-03", "delta", 0))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 delta 超 999", plan(record(op(3, "chapter", 53, "2026-12-03", "delta", 1000))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 delta 低于 −999", plan(record(op(3, "chapter", 53, "2026-12-03", "delta", -1000))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("delta −115 可减", plan(record(op(3, "chapter", 53, "2026-12-03", "delta", -115))).kind == AiPassPlanner.Result.Kind.OK);
        check("反例 set 超 999", plan(record(op(3, "chapter", 53, "2026-12-03", "set", 1000))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 set 负数", plan(record(op(3, "chapter", 53, "2026-12-03", "set", -1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 日期在未来", plan(record(op(3, "chapter", 53, "2026-12-04", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 日期早于前天", plan(record(op(3, "chapter", 53, "2026-11-30", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 日期非 ISO", plan(record(op(3, "chapter", 53, "昨天", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 mode 不认识", plan(record(op(3, "chapter", 53, "2026-12-03", "add", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 scope 不认识", plan(record(op(3, "all", null, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 clarify 空 reply", plan(resp("clarify", "", null)).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 show_list chapter 缺 bookRef", plan(resp("show_list", "", "{\"listKind\":\"chapter\",\"bookRef\":null}")).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 show_list bookRef 越界", plan(resp("show_list", "", "{\"listKind\":\"chapter\",\"bookRef\":9}")).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 show_list listKind 不认识", plan(resp("show_list", "", "{\"listKind\":\"sentence\",\"bookRef\":null}")).kind == AiPassPlanner.Result.Kind.INVALID);
        check("反例 多 op 一条坏整单丢", plan(record(
                op(1, "book", null, "2026-12-03", "delta", 2),
                op(3, "chapter", 99, "2026-12-03", "delta", 1))).kind == AiPassPlanner.Result.Kind.INVALID);

        System.out.println();
        System.out.println("AiPassPlannerHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}

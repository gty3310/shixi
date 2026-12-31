// 运行：node --test --experimental-strip-types supabase/functions/shixi-chat/contract.test.ts
import test from "node:test";
import assert from "node:assert/strict";
import {
  buildSuggestPrompt,
  buildSystemPrompt,
  extractNumbers,
  extractTimes,
  isPlanUtterance,
  TOOL,
  toolFor,
  matchChapterLock,
  PARAMETERS_SCHEMA,
  parseArgs,
  SUGGEST_PARAMETERS_SCHEMA,
  validateArgs,
  validateSuggestions,
} from "./contract.ts";

// 合成目录：序号口径与 App 侧 AiPassPlanner 一致（bookRef 按书序 1..N，
// chapterRef 全目录统一递增）。大學 12 篇＝1..12，中庸 24 篇＝13..36，
// 論語 20 篇＝37..56（陽貨是論語第 17 篇 → chapterRef 53）。
function book(bookRef: number, title: string, firstRef: number, names: string[]) {
  return {
    bookRef,
    title,
    chapters: names.map((t, i) => ({ chapterRef: firstRef + i, title: t })),
  };
}
const ctx = {
  books: [
    book(1, "大学", 1, Array.from({ length: 12 }, (_, i) => `第${i + 1}节`)),
    book(2, "中庸", 13, Array.from({ length: 24 }, (_, i) => `第${i + 1}节`)),
    book(3, "论语", 37, ["学而", "为政", "八佾", "里仁", "公冶长", "雍也", "述而", "泰伯", "子罕", "乡党",
      "先进", "颜渊", "子路", "宪问", "卫灵公", "季氏", "陽貨", "微子", "子张", "尧曰"]),
  ],
  stickyBookRef: null,
  today: "2026-12-05",
};
const blank = { reply: "", ops: null, listKind: null, bookRef: null };
const op = (over: Record<string, unknown> = {}) => ({
  bookRef: 3, scope: "chapter", chapterRef: 53, date: "2026-12-05", mode: "delta", value: 1, ...over,
});

test("strict schema: every property is required", () => {
  const props = Object.keys(PARAMETERS_SCHEMA.properties);
  assert.deepEqual([...PARAMETERS_SCHEMA.required].sort(), props.sort());
  const item = PARAMETERS_SCHEMA.properties.ops.items;
  assert.deepEqual([...item.required].sort(), Object.keys(item.properties).sort());
});

test("record ok：单篇 delta，proposal 原样保序号", () => {
  const v = validateArgs({ ...blank, action: "record", reply: "好", ops: [op({ value: 2 })] }, ctx);
  assert.equal(v.ok, true);
  assert.equal(v.action, "record");
  assert.deepEqual(v.proposal, { ops: [{ bookRef: 3, scope: "chapter", chapterRef: 53, date: "2026-12-05", mode: "delta", value: 2 }] });
});

test("record ok：整本（chapterRef 必须 null）＋一句多事", () => {
  const v = validateArgs({
    ...blank, action: "record",
    ops: [op({ bookRef: 1, scope: "book", chapterRef: null, value: 3 }), op({ date: "2026-12-04", value: -1 })],
  }, ctx);
  assert.equal(v.ok, true);
  assert.equal((v.proposal as { ops: unknown[] }).ops.length, 2);
});

test("record ok：set 单篇、前天日期", () => {
  const v = validateArgs({ ...blank, action: "record", ops: [op({ mode: "set", value: 5, date: "2026-12-03" })] }, ctx);
  assert.equal(v.ok, true);
});

test("record 反例：chapterRef 属于别的书", () => {
  const v = validateArgs({ ...blank, action: "record", ops: [op({ bookRef: 1 })] }, ctx); // chapterRef 53 是論語的
  assert.equal(v.ok, false);
  assert.match(v.errors.join(), /chapterRef/);
});

test("record 反例：整本带 chapterRef / 整本 set", () => {
  assert.equal(validateArgs({ ...blank, action: "record", ops: [op({ scope: "book" })] }, ctx).ok, false);
  assert.equal(validateArgs({ ...blank, action: "record", ops: [op({ scope: "book", chapterRef: null, mode: "set", value: 3 })] }, ctx).ok, false);
});

test("record 反例：value 越界", () => {
  for (const value of [0, -1000, 1000]) {
    assert.equal(validateArgs({ ...blank, action: "record", ops: [op({ value })] }, ctx).ok, false, `delta ${value}`);
  }
  for (const value of [-1, 1000]) {
    assert.equal(validateArgs({ ...blank, action: "record", ops: [op({ mode: "set", value })] }, ctx).ok, false, `set ${value}`);
  }
});

test("record 反例：日期越界与格式", () => {
  for (const date of ["2026-12-06", "2026-12-02", "昨天", "2026/12/05"]) {
    assert.equal(validateArgs({ ...blank, action: "record", ops: [op({ date })] }, ctx).ok, false, `date ${date}`);
  }
});

test("record 反例：ops 空/缺、bookRef 不在目录", () => {
  assert.equal(validateArgs({ ...blank, action: "record", ops: [] }, ctx).ok, false);
  assert.equal(validateArgs({ ...blank, action: "record" }, ctx).ok, false);
  assert.equal(validateArgs({ ...blank, action: "record", ops: [op({ bookRef: 9 })] }, ctx).ok, false);
});

test("clarify：须有具体反问", () => {
  const ok = validateArgs({ ...blank, action: "clarify", reply: "是哪本书读了三遍？" }, ctx);
  assert.equal(ok.ok, true);
  assert.equal(ok.proposal, null);
  assert.equal(validateArgs({ ...blank, action: "clarify", reply: " " }, ctx).ok, false);
});

test("show_list：book / chapter 两形与反例", () => {
  const b = validateArgs({ ...blank, action: "show_list", listKind: "book" }, ctx);
  assert.equal(b.ok, true);
  assert.deepEqual(b.proposal, { listKind: "book", bookRef: null });
  const c = validateArgs({ ...blank, action: "show_list", listKind: "chapter", bookRef: 3 }, ctx);
  assert.equal(c.ok, true);
  assert.deepEqual(c.proposal, { listKind: "chapter", bookRef: 3 });
  assert.equal(validateArgs({ ...blank, action: "show_list", listKind: "chapter" }, ctx).ok, false);
  assert.equal(validateArgs({ ...blank, action: "show_list", listKind: "chapter", bookRef: 9 }, ctx).ok, false);
  assert.equal(validateArgs({ ...blank, action: "show_list" }, ctx).ok, false);
});

test("none 与未知 action", () => {
  const n = validateArgs({ ...blank, action: "none", reply: "这里是记遍数的地方" }, ctx);
  assert.equal(n.ok, true);
  assert.equal(n.proposal, null);
  assert.equal(validateArgs({ ...blank, action: "explode" }, ctx).ok, false);
  assert.equal(validateArgs("not an object", ctx).ok, false);
});

test("parseArgs：对象直通、JSON 串、围栏串", () => {
  const o = { action: "none" };
  assert.equal(parseArgs(o), o);
  assert.deepEqual(parseArgs('{"action":"none"}'), o);
  assert.deepEqual(parseArgs('```json\n{"action":"none"}\n```'), o);
  assert.equal(parseArgs("没有对象"), null);
  assert.equal(parseArgs(42), null);
});

test("buildSystemPrompt：目录带序号、sticky 提示随设置出现", () => {
  const p = buildSystemPrompt(ctx);
  assert.match(p, /书3《论语》全20篇/);
  assert.match(p, /53\.陽貨/);
  assert.doesNotMatch(p, /刚才在看的那本/);
  const p2 = buildSystemPrompt({ ...ctx, stickyBookRef: 3 });
  assert.match(p2, /先考虑书3《论语》/);
});

// ---------------- 确定性语义校验：篇名锁定（A）＋遍数出处（B） ----------------

test("篇名锁定：原话点名陽貨，ops 落到微子（54）判失败并给 clarify fallback", () => {
  const v = validateArgs(
    { ...blank, action: "record", ops: [op({ chapterRef: 54, value: -1 })] },
    ctx, "陽貨多记了一遍，删掉",
  );
  assert.equal(v.ok, false);
  assert.match(v.errors.join(), /陽貨/);
  assert.equal(v.fallback?.action, "clarify");
});

test("篇名锁定：陽貨落 53 通过；简体「阳货」同样锁定", () => {
  const ok = validateArgs(
    { ...blank, action: "record", ops: [op({ chapterRef: 53, value: -1 })] },
    ctx, "陽貨多记了一遍，删掉",
  );
  assert.equal(ok.ok, true);
  const simpBad = validateArgs(
    { ...blank, action: "record", ops: [op({ chapterRef: 54, value: 2 })] },
    ctx, "阳货读了两遍",
  );
  assert.equal(simpBad.ok, false);
  const simpOk = validateArgs(
    { ...blank, action: "record", ops: [op({ chapterRef: 53, value: 2 })] },
    ctx, "阳货读了两遍",
  );
  assert.equal(simpOk.ok, true);
});

test("篇名锁定：点名了篇却整本记账判失败；点名两篇不锁定", () => {
  const bookScope = validateArgs(
    { ...blank, action: "record", ops: [op({ scope: "book", chapterRef: null, value: 2 })] },
    ctx, "陽貨读了两遍",
  );
  assert.equal(bookScope.ok, false);
  const two = validateArgs(
    { ...blank, action: "record", ops: [op({ chapterRef: 54, value: 1 })] },
    ctx, "陽貨和微子都读了一遍",
  );
  assert.equal(two.ok, true); // 同时点到两篇 → 不锁定，模型选哪篇都不拦
});

test("matchChapterLock：目录篇名带序数尾（陽貨第十七）按核心名锁定", () => {
  const ctx2 = {
    ...ctx,
    books: [book(3, "论语", 37, ["學而第一", "陽貨第十七", "微子第十八"])],
  };
  assert.equal(matchChapterLock("陽貨读了两遍", ctx2)?.chapterRef, 38);
  assert.equal(matchChapterLock("阳货读了两遍", ctx2)?.chapterRef, 38);
  assert.equal(matchChapterLock("今天读了书", ctx2), null);
  assert.equal(matchChapterLock("陽貨和微子都读了一遍", ctx2), null);
});

test("遍数出处：原话没说遍数，record 带 count 判失败并给 clarify fallback", () => {
  const v = validateArgs(
    { ...blank, action: "record", ops: [op({ bookRef: 1, scope: "book", chapterRef: null, value: 1 })] },
    ctx, "大学读了",
  );
  assert.equal(v.ok, false);
  assert.match(v.errors.join(), /没说遍数绝不许猜/);
  assert.equal(v.fallback?.action, "clarify");
});

test("遍数出处：数字对不上判失败、对得上通过（阿拉伯＋中文合成数）", () => {
  const bad = validateArgs(
    { ...blank, action: "record", ops: [op({ bookRef: 1, scope: "book", chapterRef: null, value: 3 })] },
    ctx, "大学读了两遍",
  );
  assert.equal(bad.ok, false);
  const good = validateArgs(
    { ...blank, action: "record", ops: [op({ bookRef: 1, scope: "book", chapterRef: null, value: 2 })] },
    ctx, "大学读了两遍",
  );
  assert.equal(good.ok, true);
  const hundred = validateArgs(
    { ...blank, action: "record", ops: [op({ bookRef: 1, scope: "book", chapterRef: null, value: 100 })] },
    ctx, "大学读了一百遍",
  );
  assert.equal(hundred.ok, true);
});

test("遍数出处＋篇名锁定：一句两日两条 ops 全对才通过", () => {
  const v = validateArgs(
    {
      ...blank, action: "record",
      ops: [op({ date: "2026-12-04", value: 2 }), op({ date: "2026-12-05", value: 1 })],
    },
    ctx, "陽貨昨天读了两遍，今天再加一遍",
  );
  assert.equal(v.ok, true);
  const wrongChapter = validateArgs(
    {
      ...blank, action: "record",
      ops: [op({ chapterRef: 49, date: "2026-12-04", value: 2 }), op({ chapterRef: 49, date: "2026-12-05", value: 1 })],
    },
    ctx, "陽貨昨天读了两遍，今天再加一遍",
  );
  assert.equal(wrongChapter.ok, false);
});

test("extractNumbers：阿拉伯、中文个位与合成数、两=2", () => {
  assert.deepEqual([...extractNumbers("读了 3 遍")], [3]);
  assert.deepEqual([...extractNumbers("读了二十一遍")], [21]);
  assert.deepEqual([...extractNumbers("读了一百遍")], [100]);
  assert.deepEqual([...extractNumbers("加两遍")], [2]);
  assert.deepEqual([...extractNumbers("大学读了")], []);
});

test("语义校验只在传 userText 时启用（旧调用兼容）", () => {
  const v = validateArgs({ ...blank, action: "record", ops: [op({ value: 2 })] }, ctx);
  assert.equal(v.ok, true);
});

// ---------------- v1.43.0 建议通道 ----------------

test("suggest schema: every property is required", () => {
  const props = Object.keys(SUGGEST_PARAMETERS_SCHEMA.properties);
  assert.deepEqual([...SUGGEST_PARAMETERS_SCHEMA.required].sort(), props.sort());
  const item = SUGGEST_PARAMETERS_SCHEMA.properties.suggestions.items;
  assert.deepEqual([...item.required].sort(), Object.keys(item.properties).sort());
});

const sug = (utterance: string, reason = "有规律") => ({ utterance, reason });

test("validateSuggestions ok：1-3 条与空数组（无把握合法）", () => {
  const v = validateSuggestions({ suggestions: [sug("《论语》第四章 20 遍"), sug("今天《中庸》读了一遍")] });
  assert.equal(v.ok, true);
  assert.equal(v.suggestions!.length, 2);
  const empty = validateSuggestions({ suggestions: [] });
  assert.equal(empty.ok, true);
  assert.deepEqual(empty.suggestions, []);
});

test("validateSuggestions：同句去重只留一条", () => {
  const v = validateSuggestions({ suggestions: [sug("读了一遍"), sug("读了一遍", "另一个理由")] });
  assert.equal(v.ok, true);
  assert.equal(v.suggestions!.length, 1);
});

test("validateSuggestions 反例：超 3 条、空句、超长、缺 reason、非数组", () => {
  assert.equal(validateSuggestions({ suggestions: [sug("a"), sug("b"), sug("c"), sug("d")] }).ok, false);
  assert.equal(validateSuggestions({ suggestions: [sug("  ")] }).ok, false);
  assert.equal(validateSuggestions({ suggestions: [sug("x".repeat(81))] }).ok, false);
  assert.equal(validateSuggestions({ suggestions: [{ utterance: "读了一遍" }] }).ok, false);
  assert.equal(validateSuggestions({ suggestions: [{ utterance: "读了一遍", reason: 3 }] }).ok, false);
  assert.equal(validateSuggestions({ suggestions: "不是数组" }).ok, false);
  assert.equal(validateSuggestions("not an object").ok, false);
});

test("buildSuggestPrompt：摘要拼装、无原话时无风格段、有原话才出现", () => {
  const reading = [
    { date: "2026-12-04", items: [{ book: "论语", scope: "chapter" as const, chapter: "陽貨", mode: "delta" as const, value: 2 }] },
    { date: "2026-12-05", items: [{ book: "中庸", scope: "book" as const, chapter: null, mode: "set" as const, value: 5 }] },
  ];
  const p = buildSuggestPrompt("2026-12-05", reading, null);
  assert.match(p, /今天是 2026-12-05/);
  assert.match(p, /2026-12-04：《论语》陽貨 2 遍/);
  assert.match(p, /2026-12-05：《中庸》整本 改成 5 遍/);
  assert.doesNotMatch(p, /学说法风格/);
  const p2 = buildSuggestPrompt("2026-12-05", reading, ["哎，我今天又读了《论语》的后十章"]);
  assert.match(p2, /学说法风格/);
  assert.match(p2, /后十章/);
});

// ---------------- 播放列表动作（v1.51.0） ----------------

const pctx = { ...ctx, playlist: true };
const list = (over: Record<string, unknown> = {}) => ({
  ...blank,
  action: "make_playlist",
  playlist: { bookRef: 3, fromChapterRef: 37, toChapterRef: 41, times: 3, order: "per_chapter", ...over },
});
const said = "读《论语》第一篇到第五篇，每篇三遍";

test("旧版请求：工具与提示词里都没有播放列表", () => {
  assert.equal(toolFor(ctx), TOOL);
  assert.ok(!buildSystemPrompt(ctx).includes("make_playlist"));
  assert.ok(!validateArgs(list(), ctx, said).ok);
});

test("新版请求：开放 make_playlist，strict schema 全字段 required", () => {
  const p = toolFor(pctx).function.parameters;
  assert.ok((p.properties.action.enum as string[]).includes("make_playlist"));
  assert.deepEqual([...p.required].sort(), Object.keys(p.properties).sort());
  assert.ok(buildSystemPrompt(pctx).includes("make_playlist"));
});

test("播放列表：合规提案原样带出", () => {
  const v = validateArgs(list(), pctx, said);
  assert.equal(v.ok, true);
  assert.equal(v.action, "make_playlist");
  assert.deepEqual(v.proposal, { bookRef: 3, fromChapterRef: 37, toChapterRef: 41, times: 3, order: "per_chapter" });
});

test("播放列表：跨书、倒序、遍数越界、顺序不认识都拒", () => {
  for (const bad of [{ fromChapterRef: 1 }, { toChapterRef: 99 }, { fromChapterRef: 41, toChapterRef: 37 },
    { times: 0 }, { times: 100 }, { order: "shuffle" }, { bookRef: 9 }]) {
    assert.equal(validateArgs(list(bad), pctx, said).ok, false, JSON.stringify(bad));
  }
});

test("播放列表：遍数只认跟「遍/次/轮」连着说的数字", () => {
  assert.deepEqual([...extractTimes("第一篇到第五篇，读两遍")], [2]);
  assert.deepEqual([...extractTimes("整轮读 3 轮")], [3]);
  const v = validateArgs(list({ times: 1 }), pctx, "读《论语》第一篇到第五篇");
  assert.equal(v.ok, false);
  assert.equal(v.fallback?.action, "clarify");
});

test("播放列表：明说列表／循环且没读过的话，不许落成记账", () => {
  const rec = { ...blank, action: "record", ops: [op({ chapterRef: 37, value: 3 })] };
  const v = validateArgs(rec, pctx, "论语学而整轮循环读三遍");
  assert.equal(v.ok, false);
  assert.equal(v.fallback?.action, "clarify");
  assert.ok(validateArgs(rec, pctx, "学而循环听了三遍").ok);
  assert.ok(validateArgs(rec, ctx, "论语学而整轮循环读三遍").ok); // 旧版请求行为不变
});

test("播放列表：「读第几篇到第几篇」没说读过，就是安排", () => {
  for (const t of ["读《论语》第一篇到第三篇，每篇两遍", "论语学而到里仁听三遍"]) assert.equal(isPlanUtterance(t), true, t);
  for (const t of ["学而到里仁读了三遍", "昨天读学而到里仁三遍", "论语学而读两遍", "学而加到五遍"]) assert.equal(isPlanUtterance(t), false, t);
});

// ---------------- 多段列表与多轮对话（v1.52.0） ----------------

const rctx = { ...pctx, playlistRanges: true };
const range = (from: number, to: number, bookRef = 3) => ({ bookRef, fromChapterRef: from, toChapterRef: to });
const one = (over: Record<string, unknown> = {}) => ({
  ranges: [range(37, 37), range(39, 41)],
  times: 3,
  order: "per_chapter",
  ...over,
});
const batch = (...lists: unknown[]) => ({ ...blank, action: "make_playlist", playlist: { lists } });
const rlist = (times: number) => batch(one({ times }));
const turns = (...t: string[]) => t.map((content, i) => ({ role: i % 2 ? "assistant" : "user", content }));

test("多段列表：新版给 ranges，原样带出；篇与书对不上照拒", () => {
  const v = validateArgs(rlist(3), rctx, said);
  assert.equal(v.ok, true);
  assert.deepEqual(v.proposal, rlist(3).playlist);
  const bad = batch(one({ ranges: [range(37, 99)] }));
  assert.equal(validateArgs(bad, rctx, said).ok, false);
  const items = (toolFor(rctx).function.parameters.properties as Record<string, any>).playlist;
  assert.deepEqual([...items.required].sort(), ["lists"]);
  assert.ok(buildSystemPrompt(rctx).includes("几段"));
  assert.ok(!buildSystemPrompt(pctx).includes("几段"));
});

test("多轮：遍数在前面说过，后面回「确定了」也认；改口以最后一次为准", () => {
  const h = turns("排个列表：论语第1篇和第3到5篇，每篇25遍", "对吗？", "这样吧 每篇 20 遍", "对吗？", "确定了 可以的");
  assert.equal(validateArgs(rlist(20), rctx, "确定了 可以的", h).ok, true);
  assert.equal(validateArgs(rlist(25), rctx, "确定了 可以的", h).ok, false);
});

test("多轮：谈着列表时，没说读过的话不许记账；上一件办完后不受影响", () => {
  const rec = { ...blank, action: "record", ops: [op({ chapterRef: 37, value: 20 })] };
  const h = turns("帮我建立一个播放器", "读哪几篇？", "学而 各要读 20 遍呢");
  assert.equal(validateArgs(rec, rctx, "学而 各要读 20 遍呢", h).ok, false);
  assert.ok(validateArgs(rec, rctx, "学而读了20遍", turns("帮我建立一个播放器", "读哪几篇？", "学而读了20遍")).ok);
  const after = turns("建个列表", "已建播放列表：《论语》第1篇 ×2", "学而 20 遍");
  assert.ok(validateArgs(rec, rctx, "学而 20 遍", after).ok);
});

test("一次多个列表：各有遍数顺序，任一个不合规整单不过", () => {
  const two = batch(one({ times: 20 }), one({ times: 30, order: "rounds" }));
  const h = turns("建两个列表，第一个每篇20遍", "第二个几遍？", "30遍，整轮循环");
  const v = validateArgs(two, rctx, "30遍，整轮循环", h);
  assert.equal(v.ok, true);
  assert.deepEqual(v.proposal, two.playlist);
  assert.equal(validateArgs(batch(one({ times: 20 }), one({ times: 7 })), rctx, "30遍", h).ok, false);
  assert.equal(validateArgs(batch(), rctx, said).ok, false);
});

test("跨书：一个列表可含几本书的篇，按给定先后；每段的书与篇要对得上", () => {
  const other = ctx.books.find((b) => b.bookRef !== 3)!;
  const ref = other.chapters[0].chapterRef;
  const cross = batch(one({ ranges: [range(39, 39), range(ref, ref, other.bookRef)] }));
  const v = validateArgs(cross, rctx, said);
  assert.equal(v.ok, true);
  assert.deepEqual(v.proposal, cross.playlist);
  assert.equal(validateArgs(batch(one({ ranges: [range(ref, ref, 3)] })), rctx, said).ok, false);
});

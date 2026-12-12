// 运行：node --test --experimental-strip-types supabase/functions/shixi-chat/explain.test.ts
import test from "node:test";
import assert from "node:assert/strict";
import {
  buildExplainPrompt,
  cleanExplainInput,
  EXPLAIN_PARAMETERS_SCHEMA,
  expectedChips,
  normalizeForMatch,
  validateExplanation,
  verifySources,
} from "./explain.ts";

const base = { text: "子畏于匡。", book: "论语", chapter: "子罕第九" };

test("入参清洗：只认四个快捷项、按固定顺序、问题与原文截长", () => {
  const i = cleanExplainInput({ ...base, chips: ["历代怎么讲", "瞎写", "字词解释"], ask: " 固和必？ " })!;
  assert.deepEqual(i.chips, ["字词解释", "历代怎么讲"]);
  assert.equal(i.ask, "固和必？");
  assert.equal(i.prior, "");
  const long = cleanExplainInput({ ...base, text: "子".repeat(900), chips: ["白话翻译"] })!;
  assert.equal(long.text.length, 800);
});

test("入参清洗：原文为空、或既无快捷项又无问题 → 坏请求；追问可不带快捷项", () => {
  assert.equal(cleanExplainInput({ ...base, text: " ", chips: ["白话翻译"] }), null);
  assert.equal(cleanExplainInput({ ...base, chips: [], ask: " " }), null);
  const f = cleanExplainInput({ ...base, chips: [], followup: "那「必」呢？", prior: "上文" })!;
  assert.equal(f.followup, "那「必」呢？");
  assert.equal(f.prior, "上文");
});

test("应交回的节：快捷项＋你问；追问只要一节", () => {
  assert.deepEqual(expectedChips(cleanExplainInput({ ...base, chips: ["白话翻译"], ask: "问" })!), ["白话翻译", "你问"]);
  assert.deepEqual(expectedChips(cleanExplainInput({ ...base, chips: ["白话翻译"], followup: "再问" })!), ["追问"]);
});

test("提示词：含出处纪律、节顺序、原文；追问带上文", () => {
  const p = buildExplainPrompt(cleanExplainInput({ ...base, chips: ["字词解释", "白话翻译"] })!);
  assert.match(p, /逐字照抄/);
  assert.match(p, /绝不编造/);
  assert.match(p, /chip 分别填：字词解释、白话翻译/);
  assert.match(p, /原文：子畏于匡。/);
  const f = buildExplainPrompt(cleanExplainInput({ ...base, chips: [], followup: "再问", prior: "此前" })!);
  assert.match(f, /这是追问/);
  assert.match(f, /此前的解读：\n此前/);
});

test("schema：strict 要求每层都 additionalProperties=false 且字段全列 required", () => {
  const walk = (s: Record<string, unknown>) => {
    if (s.properties) {
      assert.equal(s.additionalProperties, false);
      assert.deepEqual([...(s.required as string[])].sort(), Object.keys(s.properties as object).sort());
      for (const v of Object.values(s.properties as Record<string, Record<string, unknown>>)) walk(v);
    }
    if (s.items) walk(s.items as Record<string, unknown>);
  };
  walk(EXPLAIN_PARAMETERS_SCHEMA as unknown as Record<string, unknown>);
});

const inp = cleanExplainInput({ ...base, chips: ["字词解释", "白话翻译"], ask: "什么意思" })!;
const src = (o: Record<string, string>) => ({ author: "", work: "", locator: "", quote: "", url: "", ...o });

test("校验：合法参数按应交顺序规整，标题带问题，出处去书名号、verified 先为 false", () => {
  const v = validateExplanation({
    sections: [
      { chip: "你问", points: [{ text: "答", source: null }] },
      { chip: "白话翻译", points: [{ text: "孔子在匡地被围困。", source: null }] },
      { chip: "字词解释", points: [{ text: "兹：此。", source: src({ author: "朱熹", work: "《论语集注》", quote: "兹，此也", url: "https://ctext.org/a" }) }] },
    ],
  }, inp);
  assert.equal(v.ok, true, v.errors.join(";"));
  assert.deepEqual(v.sections!.map((s) => s.chip), ["字词解释", "白话翻译", "你问"]);
  assert.equal(v.sections![2].title, "你问：什么意思");
  assert.equal(v.sections![0].points[0].source!.work, "论语集注");
  assert.equal(v.sections![0].points[0].source!.verified, false);
});

test("校验：缺节、多节、重复、空点都不过", () => {
  const ok = { chip: "白话翻译", points: [{ text: "t", source: null }] };
  const r1 = validateExplanation({ sections: [ok] }, inp);
  assert.equal(r1.ok, false);
  assert.ok(r1.errors.some((e) => e.includes("缺了「字词解释」")));
  const r2 = validateExplanation({ sections: [ok, ok, { chip: "出处背景", points: [{ text: "x", source: null }] }] }, inp);
  assert.ok(r2.errors.some((e) => e.includes("重复")) && r2.errors.some((e) => e.includes("没要求")));
  const r3 = validateExplanation({ sections: [{ chip: "字词解释", points: [{ text: " ", source: null }] }] }, inp);
  assert.ok(r3.errors.some((e) => e.includes("空的")));
  assert.equal(validateExplanation("x", inp).ok, false);
});

test("校验：出处既无作者也无书名当没有；非 http 网址清空", () => {
  const v = validateExplanation({
    sections: [
      { chip: "字词解释", points: [
        { text: "a", source: src({ quote: "q", url: "https://x" }) },
        { text: "b", source: src({ author: "朱熹", url: "javascript:1" }) },
      ] },
      { chip: "白话翻译", points: [{ text: "c", source: null }] },
      { chip: "你问", points: [{ text: "d", source: null }] },
    ],
  }, inp);
  assert.equal(v.ok, true);
  assert.equal(v.sections![0].points[0].source, null);
  assert.equal(v.sections![0].points[1].source!.url, "");
});

test("规整：去标签、实体、空白与标点", () => {
  assert.equal(normalizeForMatch("<p>兹，此也，<b>孔子</b>自謂。</p>&nbsp;&#23376;"), "兹此也孔子自謂子");
  assert.equal(normalizeForMatch("<script>var a='兹此也';</script>正文"), "正文");
});

test("核实：引文在网页里才算；抓不到、对不上、太短、没网址都不算；同一网址只抓一次", async () => {
  const sections = [{
    chip: "字词解释", title: "字词解释", points: [
      { text: "1", source: { author: "朱熹", work: "论语集注", locator: "", quote: "兹，此也，孔子自谓。", url: "https://ok", verified: false } },
      { text: "2", source: { author: "朱熹", work: "论语集注", locator: "", quote: "道之显者谓之文", url: "https://ok", verified: false } },
      { text: "3", source: { author: "某", work: "某书", locator: "", quote: "这句网页里没有", url: "https://ok", verified: false } },
      { text: "4", source: { author: "某", work: "某书", locator: "", quote: "抓不到的页", url: "https://down", verified: false } },
      { text: "5", source: { author: "某", work: "某书", locator: "", quote: "兹此", url: "https://ok", verified: false } },
      { text: "6", source: { author: "某", work: "某书", locator: "", quote: "没有网址的引文", url: "", verified: true } },
      { text: "7", source: null },
    ],
  }];
  const fetched: string[] = [];
  const r = await verifySources(sections, async (u) => {
    fetched.push(u);
    if (u === "https://ok") return "<div>兹，此也，孔子自謂。</div><p>兹，此也，孔子自谓。道之顯者謂之文……道之显者谓之文，盖礼乐制度之谓。</p>";
    throw new Error("down");
  });
  const v = sections[0].points.map((p) => p.source?.verified ?? null);
  assert.deepEqual(v, [true, true, false, false, false, false, null]);
  assert.deepEqual(r, { verified: 2, total: 6 });
  assert.deepEqual(fetched.sort(), ["https://down", "https://ok"]);
});

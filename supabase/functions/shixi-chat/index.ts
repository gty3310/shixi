// shixi-chat — 弦歌（时习）App「AI 记遍数」的云端解析函数（Supabase Edge Function）
//
// 设计：docs/ai-chat-bubble/DESIGN-V2.md（v2 地基，与知行 task-agent 同构）。
// 本函数做两件事，共用同一把钥匙与同一套纪律（模型链、回喂重试、
// fail-closed、限速、日志只打计数）：
// 1) 记账通道（默认）：把用户一句记遍数的话经 strict tool calling
//    （propose_pass_action）翻成结构化提案。
// 2) 建议通道（v1.43.0，kind="suggest"）：据近 14 天记账摘要（＋隐私
//    开关打开时才附的已落账原话）经 propose_suggestions 给至多 3 条
//    「今天大概会说的话」候选句；点发后仍走记账通道，建议不直接落账。
// 3) 解读通道（查询一期，kind="explain"）：选句「查询 · 问 AI」——两步走：
//    ①检索：OpenRouter web 插件找候选网页，服务端自己抓页、截出与原文相关的
//    段落编号成资料；②作答：模型依据资料经 propose_explanation 分节交回，出处
//    只能引资料编号，网址由服务端回填，引文在已抓的整页上核对，对上才标
//    verified（契约见 explain.ts）。与记遍数无关，不碰任何记账。
// 它不连数据库、不读 service_role——手里只有一把钥匙
// OPENROUTER_API_KEY（项目级 Secrets）。
//
// 契约：
// - 入参 JSON：{
//     messages: [{ role: "user"|"assistant", content: string }]  // 最近若干轮，最后一条是用户这句
//     catalog: [{ bookRef, title, chapters: [{ chapterRef, title }] }]  // 序号是临时指代
//     stickyBookRef: number|null,  // 用户刚才在看的那本书的序号（可缺省）
//     today: "YYYY-MM-DD"
//   }
//   真实 bookId/chapterIndex 从不下发给模型；App 自己保存序号→id 映射。
// - 成功：200 { ok:true, model, action, reply, proposal|null, attempts }
//   action=record 时 proposal={ops:[…]}（序号形态）；show_list 时
//   proposal={listKind, bookRef}；clarify/none 时 proposal=null，reply 是要
//   显示给用户的话（clarify 是反问，none 是说明）。
// - 失败（校验两次不过/上游全败）：200 { ok:false, reason, errors?, attempts }
//   （fail-closed：App 只显示一句大白话，不出卡、不落账）。
// - 模型线（与知行共享基线，见 docs/ai-chat-bubble/LLM-BASELINE.md）：
//   gpt-oss-120b 优先（OpenRouter 上 strict/tools 支持最广），qwen3-32b 兜底；
//   data_collection=deny；不用 require_parameters（知行 2026-12-05 实测它把
//   端点筛到零、上游回 404，已去掉——合规靠 validateArgs 校验＋重试＋
//   fail-closed）；parallel_tool_calls=false；SHIXI_CHAT_MODEL 设了则只走该
//   单模型（覆盖口，动用须记理由与回收时间）。
// - 部署：supabase functions deploy shixi-chat；复用项目级 secret
//   OPENROUTER_API_KEY，Key 永不进仓库、永不进 APK。
//
// Secrets / 环境变量：
//   OPENROUTER_API_KEY  必需，唯一钥匙（与知行同账号、同一个 key）
//   SHIXI_CHAT_MODEL    可选，覆盖口：设了只走该单模型；默认走共享模型链
//   SHIXI_RATE_PER_MIN  可选，默认 10
//   SHIXI_RATE_PER_DAY  可选，默认 100
//   SHIXI_EXPLAIN_PER_DAY 可选，解读通道每 IP 每天次数，默认 30（联网检索按次计费）
//
// 限速强度如实说明：Edge Function 是无状态多实例，本函数的内存计数只是
// best-effort——挡得住随手滥用，挡不住分布式硬刷。硬闸在 OpenRouter
// 后台给这把 key 设的月度消费上限（见 DESIGN.md §6）。登录可选是产品口径
// （用户 2026-12-05 定），强制登录是未来备选杠杆，现阶段不做重型防滥用。
// 本函数不写任何数据库存计数，也不在日志里记录用户原话（只打计数与阶段）。

import {
  type CatalogBook,
  type ChatContext,
  type SuggestReadingDay,
  type SuggestReadingItem,
  buildSuggestPrompt,
  buildSystemPrompt,
  parseArgs,
  SUGGEST_TOOL,
  SUGGEST_TOOL_NAME,
  TOOL_NAME,
  toolFor,
  validateArgs,
  validateSuggestions,
} from "./contract.ts";
import {
  buildDocs,
  buildExplainPrompt,
  buildExplainUserMessage,
  buildSearchQuery,
  cleanExplainInput,
  collectCandidateUrls,
  type ExplainDoc,
  EXPLAIN_TOOL,
  EXPLAIN_TOOL_NAME,
  type ExplainInput,
  validateExplanation,
  requireSources,
  verifySources,
} from "./explain.ts";

const OPENROUTER_API_KEY = Deno.env.get("OPENROUTER_API_KEY") ?? "";
const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const DEFAULT_MODELS = ["openai/gpt-oss-120b", "qwen/qwen3-32b"];
const OVERRIDE_MODEL = Deno.env.get("SHIXI_CHAT_MODEL") ?? "";
const MODELS = OVERRIDE_MODEL ? [OVERRIDE_MODEL] : DEFAULT_MODELS;
const MAX_HISTORY = 12;
const MAX_CONTENT = 4000;
const MAX_BOOKS = 32;
const MAX_CHAPTERS_PER_BOOK = 1000;
const MAX_CHAPTERS_TOTAL = 2000;
const MAX_TITLE = 100;
const UPSTREAM_TIMEOUT_MS = 30_000;

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });
}

// ---------- 限速（best-effort，内存滑动窗口；口径与 v1 不变） ----------
const rateHits = new Map<string, number[]>();
const RATE_PER_MIN = parseInt(Deno.env.get("SHIXI_RATE_PER_MIN") ?? "10");
const RATE_PER_DAY = parseInt(Deno.env.get("SHIXI_RATE_PER_DAY") ?? "100");

function rateLimited(ip: string): boolean {
  const now = Date.now();
  const dayAgo = now - 24 * 3600 * 1000;
  const hits = (rateHits.get(ip) ?? []).filter((t) => t > dayAgo);
  const lastMin = hits.filter((t) => t > now - 60 * 1000).length;
  if (lastMin >= RATE_PER_MIN || hits.length >= RATE_PER_DAY) {
    rateHits.set(ip, hits);
    return true;
  }
  hits.push(now);
  rateHits.set(ip, hits);
  return false;
}

// ---------- 请求清洗（不信任客户端自律，服务端再钳一遍） ----------
type Msg = Record<string, unknown>;

function cleanHistory(raw: unknown): Msg[] {
  if (!Array.isArray(raw)) return [];
  const out: Msg[] = [];
  for (const m of raw.slice(-MAX_HISTORY)) {
    if (typeof m !== "object" || m === null) continue;
    const role = (m as Msg).role;
    const content = (m as Msg).content;
    if ((role !== "user" && role !== "assistant") || typeof content !== "string") continue;
    if (!content.trim()) continue;
    out.push({ role, content: content.slice(0, MAX_CONTENT) });
  }
  return out;
}

function cleanContext(b: Record<string, unknown>): ChatContext | null {
  const today = typeof b.today === "string" && /^\d{4}-\d{2}-\d{2}$/.test(b.today)
    ? b.today
    : null;
  if (!today) return null;
  const rawBooks = Array.isArray(b.catalog) ? b.catalog : [];
  const books: CatalogBook[] = [];
  const seenBookRefs = new Set<number>();
  const seenChapterRefs = new Set<number>();
  let totalChapters = 0;
  for (const rb of rawBooks.slice(0, MAX_BOOKS)) {
    if (typeof rb !== "object" || rb === null) continue;
    const o = rb as Record<string, unknown>;
    if (typeof o.bookRef !== "number" || !Number.isInteger(o.bookRef) || (o.bookRef as number) <= 0) continue;
    if (seenBookRefs.has(o.bookRef as number)) continue;
    if (typeof o.title !== "string" || !o.title.trim()) continue;
    const chapters: { chapterRef: number; title: string }[] = [];
    const rawChs = Array.isArray(o.chapters) ? o.chapters : [];
    for (const rc of rawChs.slice(0, MAX_CHAPTERS_PER_BOOK)) {
      if (typeof rc !== "object" || rc === null) continue;
      const c = rc as Record<string, unknown>;
      if (typeof c.chapterRef !== "number" || !Number.isInteger(c.chapterRef) || (c.chapterRef as number) <= 0) continue;
      if (seenChapterRefs.has(c.chapterRef as number)) continue;
      if (typeof c.title !== "string" || !c.title.trim()) continue;
      seenChapterRefs.add(c.chapterRef as number);
      chapters.push({
        chapterRef: c.chapterRef as number,
        title: (c.title as string).slice(0, MAX_TITLE),
      });
      totalChapters++;
      if (totalChapters > MAX_CHAPTERS_TOTAL) return null;
    }
    if (chapters.length === 0) continue;
    seenBookRefs.add(o.bookRef as number);
    books.push({
      bookRef: o.bookRef as number,
      title: (o.title as string).slice(0, MAX_TITLE),
      chapters,
    });
  }
  if (books.length === 0) return null;
  const stickyBookRef = typeof b.stickyBookRef === "number" &&
      books.some((bk) => bk.bookRef === b.stickyBookRef)
    ? b.stickyBookRef as number
    : null;
  const playlist = Array.isArray(b.features) && b.features.includes("playlist");
  const playlistRanges = playlist && (b.features as unknown[]).includes("playlist_ranges");
  return { books, stickyBookRef, today, playlist, playlistRanges };
}

// ---------- 上游调用 ----------
interface CallOutcome {
  kind: "tool" | "no_tool" | "http_error";
  status?: number;
  detail?: string;
  assistant?: Msg; // 原样回带的 assistant 消息（重试时回喂用）
  toolCallId?: string;
  args?: unknown;
}

interface CallOptions {
  /** OpenRouter 插件（解读通道用 web 检索） */
  plugins?: unknown[];
  maxTokens?: number;
  timeoutMs?: number;
}

async function callModel(
  model: string,
  messages: Msg[],
  tool: unknown,
  toolName: string,
  opts: CallOptions = {},
): Promise<CallOutcome> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), opts.timeoutMs ?? UPSTREAM_TIMEOUT_MS);
  try {
    const r = await fetch(OPENROUTER_URL, {
      method: "POST",
      signal: ctrl.signal,
      headers: {
        "Authorization": `Bearer ${OPENROUTER_API_KEY}`,
        "Content-Type": "application/json",
        "X-Title": "Shixi shixi-chat",
      },
      body: JSON.stringify({
        model,
        temperature: 0,
        messages,
        tools: [tool],
        tool_choice: { type: "function", function: { name: toolName } },
        parallel_tool_calls: false,
        max_tokens: opts.maxTokens ?? 1500,
        // 与知行同口径：供应商可传数据、不许留存训练
        provider: { data_collection: "deny" },
        ...(opts.plugins ? { plugins: opts.plugins } : {}),
      }),
    });
    const text = await r.text();
    if (!r.ok) return { kind: "http_error", status: r.status, detail: text.slice(0, 300) };
    let body: Record<string, unknown>;
    try { body = JSON.parse(text); } catch { return { kind: "http_error", status: 502, detail: "bad_json" }; }
    const choice = (body.choices as Msg[] | undefined)?.[0];
    const msg = choice?.message as Msg | undefined;
    const calls = msg?.tool_calls as Msg[] | undefined;
    const call = calls?.find((c) => (c.function as Msg | undefined)?.name === toolName) ?? calls?.[0];
    if (!msg || !call) return { kind: "no_tool", detail: String(msg?.content ?? "").slice(0, 300) };
    const fn = call.function as Msg;
    return {
      kind: "tool",
      assistant: { role: "assistant", content: msg.content ?? null, tool_calls: [call] },
      toolCallId: String(call.id ?? "call_0"),
      args: parseArgs(fn.arguments),
    };
  } catch (e) {
    return { kind: "http_error", status: 504, detail: String(e).slice(0, 200) };
  } finally {
    clearTimeout(timer);
  }
}

// ---------- 建议通道（v1.43.0）：kind="suggest" 的独立请求类型 ----------
// 输入：{ kind:"suggest", today, reading:[{date, items:[{book, scope,
// chapter, mode, value}]}], userTexts?: string[] }。reading 是近 14 天记账
// 摘要（阅读记录）；userTexts 是近几天已落账原话——只有 App 侧隐私开关
// 打开时才会带，关时请求里根本没有这个字段（隐私门在 App 组装处）。
// 输出：200 { ok:true, kind:"suggest", model, suggestions:[{utterance,
// reason}], attempts }；失败同记账通道纪律 fail-closed 回 ok:false，
// App 收到就回落本地规律引擎。日志只打计数，不记摘要与原话内容。
const MAX_SUGGEST_DAYS = 14;
const MAX_SUGGEST_ITEMS_PER_DAY = 40;
const MAX_SUGGEST_TEXTS = 12;
const MAX_SUGGEST_TEXT_LEN = 500;

interface SuggestInput {
  today: string;
  reading: SuggestReadingDay[];
  userTexts: string[] | null;
}

function cleanSuggestInput(b: Record<string, unknown>): SuggestInput | null {
  const today = typeof b.today === "string" && /^\d{4}-\d{2}-\d{2}$/.test(b.today)
    ? b.today
    : null;
  if (!today || !Array.isArray(b.reading)) return null;
  const reading: SuggestReadingDay[] = [];
  for (const rd of b.reading.slice(-MAX_SUGGEST_DAYS)) {
    if (typeof rd !== "object" || rd === null) continue;
    const o = rd as Record<string, unknown>;
    if (typeof o.date !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(o.date)) continue;
    if (!Array.isArray(o.items)) continue;
    const items: SuggestReadingItem[] = [];
    for (const ri of o.items.slice(0, MAX_SUGGEST_ITEMS_PER_DAY)) {
      if (typeof ri !== "object" || ri === null) continue;
      const it = ri as Record<string, unknown>;
      if (typeof it.book !== "string" || !(it.book as string).trim()) continue;
      if (it.scope !== "chapter" && it.scope !== "book") continue;
      if (it.mode !== "delta" && it.mode !== "set") continue;
      if (typeof it.value !== "number" || !Number.isInteger(it.value) ||
          (it.value as number) < -99 || (it.value as number) > 999) continue;
      const chapter = typeof it.chapter === "string" && (it.chapter as string).trim()
        ? (it.chapter as string).slice(0, MAX_TITLE)
        : null;
      if (it.scope === "chapter" && !chapter) continue;
      items.push({
        book: (it.book as string).slice(0, MAX_TITLE),
        scope: it.scope as "chapter" | "book",
        chapter,
        mode: it.mode as "delta" | "set",
        value: it.value as number,
      });
    }
    if (items.length) reading.push({ date: o.date as string, items });
  }
  // reading 是合法数组但没有有效记录：不算坏请求——handleSuggest 直接回
  // 空建议（没有规律可循就不许硬凑，与 validateSuggestions 允许空数组同口径）。
  let userTexts: string[] | null = null;
  if (Array.isArray(b.userTexts)) {
    const texts: string[] = [];
    for (const t of b.userTexts.slice(-MAX_SUGGEST_TEXTS)) {
      if (typeof t !== "string") continue;
      const s = t.trim().slice(0, MAX_SUGGEST_TEXT_LEN);
      if (s) texts.push(s);
    }
    if (texts.length) userTexts = texts;
  }
  return { today, reading, userTexts };
}

async function handleSuggest(body: Record<string, unknown>, ip: string): Promise<Response> {
  const input = cleanSuggestInput(body);
  if (!input) return json({ ok: false, kind: "suggest", reason: "bad_request" }, 400);
  if (input.reading.length === 0) {
    console.log(JSON.stringify({ stage: "suggest_empty", ip }));
    return json({ ok: true, kind: "suggest", model: MODELS[0], suggestions: [], attempts: 0 });
  }
  const itemCount = input.reading.reduce((n, d) => n + d.items.length, 0);
  // 只打计数日志，绝不记录摘要与原话
  console.log(JSON.stringify({
    stage: "suggest_call",
    ip,
    days: input.reading.length,
    items: itemCount,
    texts: input.userTexts?.length ?? 0,
  }));
  const base: Msg[] = [
    { role: "system", content: buildSuggestPrompt(input.today, input.reading, input.userTexts) },
    { role: "user", content: "请给出今天的建议" },
  ];
  let lastReason = "upstream_failed";
  let lastErrors: string[] | undefined;
  let attempts = 0;
  for (const model of MODELS) {
    let messages = base;
    // 与记账通道同一纪律：每线首调＋校验回喂重试 1 次
    for (let round = 0; round < 2; round++) {
      attempts++;
      const res = await callModel(model, messages, SUGGEST_TOOL, SUGGEST_TOOL_NAME);
      if (res.kind === "http_error") {
        lastReason = `http_${res.status}`;
        console.log(JSON.stringify({ stage: "suggest_upstream", model, status: res.status }));
        break;
      }
      if (res.kind === "no_tool") {
        lastReason = "no_tool_call";
        console.log(JSON.stringify({ stage: "suggest_no_tool", model }));
        break;
      }
      const v = validateSuggestions(res.args);
      if (v.ok) {
        console.log(JSON.stringify({
          stage: "suggest_ok",
          model,
          count: v.suggestions!.length,
          attempts,
        }));
        return json({
          ok: true,
          kind: "suggest",
          model,
          suggestions: v.suggestions,
          attempts,
        });
      }
      lastReason = "validation_failed";
      lastErrors = v.errors;
      console.log(JSON.stringify({ stage: "suggest_invalid", model, round, errors: v.errors }));
      if (round === 0) {
        messages = [
          ...base,
          res.assistant!,
          {
            role: "tool",
            tool_call_id: res.toolCallId,
            content: "校验没通过，请修正后重新调用 propose_suggestions：\n- " + v.errors.join("\n- "),
          },
        ];
      }
    }
    if (lastReason === "validation_failed") break;
  }
  return json({ ok: false, kind: "suggest", reason: lastReason, errors: lastErrors, attempts });
}

// ---------- 解读通道（查询一期）：kind="explain" ----------
// 输入：{ kind:"explain", text, book, chapter, chips:[…], ask, followup?, prior? }
// 输出：200 { ok:true, kind:"explain", model, sections:[{chip,title,points:[{text,
// source:{author,work,locator,quote,url,verified}|null}]}], verified, sources, attempts }
// 失败同其他通道 fail-closed：200 { ok:false, kind:"explain", reason, errors?, attempts }。
// 日志只打计数（原文长度、节数、出处核实数），不记原文与问题。
const EXPLAIN_PER_DAY = parseInt(Deno.env.get("SHIXI_EXPLAIN_PER_DAY") ?? "30");
const EXPLAIN_TIMEOUT_MS = 45_000;
// App 读超时 90s：整个解读请求的总预算留余量；检索阶段单独限时
const EXPLAIN_BUDGET_MS = 80_000;
const SEARCH_TIMEOUT_MS = 20_000;
const PAGE_TIMEOUT_MS = 6_000;
const PAGE_MAX_BYTES = 2_000_000;
const explainHits = new Map<string, number[]>();

function explainLimited(ip: string): boolean {
  const dayAgo = Date.now() - 24 * 3600 * 1000;
  const hits = (explainHits.get(ip) ?? []).filter((t) => t > dayAgo);
  if (hits.length >= EXPLAIN_PER_DAY) {
    explainHits.set(ip, hits);
    return true;
  }
  hits.push(Date.now());
  explainHits.set(ip, hits);
  return false;
}

/** 抓一个出处网页的文本（核对引文用）：限时、限大小、按页面声明的编码解码（含 GBK） */
async function fetchPageText(url: string): Promise<string | null> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), PAGE_TIMEOUT_MS);
  try {
    const r = await fetch(url, {
      signal: ctrl.signal,
      redirect: "follow",
      headers: { "User-Agent": "Mozilla/5.0 (compatible; ShixiExplainVerifier/1.0)" },
    });
    if (!r.ok || !r.body) return null;
    const reader = r.body.getReader();
    const chunks: Uint8Array[] = [];
    let size = 0;
    while (size < PAGE_MAX_BYTES) {
      const { done, value } = await reader.read();
      if (done || !value) break;
      chunks.push(value);
      size += value.length;
    }
    try { await reader.cancel(); } catch { /* 已读完 */ }
    const buf = new Uint8Array(size);
    let off = 0;
    for (const c of chunks) { buf.set(c.subarray(0, Math.min(c.length, size - off)), off); off += c.length; if (off >= size) break; }
    const head = new TextDecoder("latin1").decode(buf.subarray(0, 4096));
    const ct = r.headers.get("content-type") ?? "";
    const m = /charset=["']?([\w-]+)/i.exec(ct) ?? /charset=["']?([\w-]+)/i.exec(head);
    let enc = (m?.[1] ?? "utf-8").toLowerCase();
    if (enc === "gb2312" || enc === "gbk") enc = "gb18030";
    try { return new TextDecoder(enc).decode(buf); } catch { return new TextDecoder("utf-8").decode(buf); }
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * 检索阶段：让联网插件按检索词搜，收回候选网址（annotations 优先），
 * 服务端自己抓页并截成资料。任何一步失败都只是资料少，不让整个请求失败。
 */
async function gatherDocs(input: ExplainInput, model: string): Promise<{ docs: ExplainDoc[]; candidates: number }> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), SEARCH_TIMEOUT_MS);
  let urls: string[] = [];
  try {
    const r = await fetch(OPENROUTER_URL, {
      method: "POST",
      signal: ctrl.signal,
      headers: {
        "Authorization": `Bearer ${OPENROUTER_API_KEY}`,
        "Content-Type": "application/json",
        "X-Title": "Shixi shixi-chat",
      },
      body: JSON.stringify({
        model,
        temperature: 0,
        max_tokens: 600,
        provider: { data_collection: "deny" },
        plugins: [{ id: "web", max_results: 8 }],
        messages: [
          { role: "system", content: "你是检索助手。根据搜索结果，逐条列出与这段古文的注释、译文、历代解说相关的网页：每条一行，写网址和一句要点。优先古籍原文与历代注本页面。" },
          { role: "user", content: buildSearchQuery(input) },
        ],
      }),
    });
    if (r.ok) {
      const body = await r.json() as Record<string, unknown>;
      const msg = ((body.choices as Msg[] | undefined)?.[0]?.message ?? {}) as Msg;
      urls = collectCandidateUrls(msg.annotations, msg.content, 8);
    } else {
      console.log(JSON.stringify({ stage: "explain_search_upstream", model, status: r.status }));
    }
  } catch (e) {
    console.log(JSON.stringify({ stage: "explain_search_error", detail: String(e).slice(0, 120) }));
  } finally {
    clearTimeout(timer);
  }
  const pages: { url: string; html: string }[] = [];
  await Promise.all(urls.map(async (url, i) => {
    const html = await fetchPageText(url);
    if (html) pages[i] = { url, html };
  }));
  const docs = buildDocs(pages.filter(Boolean), [input.text, input.alt].filter(Boolean));
  return { docs, candidates: urls.length };
}

async function handleExplain(body: Record<string, unknown>, ip: string): Promise<Response> {
  const started = Date.now();
  const input: ExplainInput | null = cleanExplainInput(body);
  if (!input) return json({ ok: false, kind: "explain", reason: "bad_request" }, 400);
  if (explainLimited(ip)) {
    return json({ ok: false, kind: "explain", reason: "daily_limit" });
  }
  console.log(JSON.stringify({
    stage: "explain_call",
    ip,
    textLen: input.text.length,
    chips: input.chips.length,
    ask: !!input.ask,
    followup: !!input.followup,
  }));
  const { docs, candidates } = await gatherDocs(input, MODELS[0]);
  console.log(JSON.stringify({ stage: "explain_docs", candidates, docs: docs.length, ms: Date.now() - started }));
  // 回答必须来自网页资料：一份都没检索到就直接说，不再让模型凭记忆写
  if (docs.length === 0) return json({ ok: false, kind: "explain", reason: "no_sources", attempts: 0 });
  const base: Msg[] = [
    { role: "system", content: buildExplainPrompt(input, docs) },
    { role: "user", content: buildExplainUserMessage(input) },
  ];
  let lastReason = "upstream_failed";
  let lastErrors: string[] | undefined;
  let attempts = 0;
  for (const model of MODELS) {
    let messages = base;
    for (let round = 0; round < 2; round++) {
      const left = EXPLAIN_BUDGET_MS - (Date.now() - started);
      if (left < 10_000) { lastReason = lastReason === "upstream_failed" ? "timeout" : lastReason; break; }
      attempts++;
      const res = await callModel(model, messages, EXPLAIN_TOOL, EXPLAIN_TOOL_NAME, {
        maxTokens: 4000,
        timeoutMs: Math.min(EXPLAIN_TIMEOUT_MS, left - 3_000),
      });
      if (res.kind === "http_error") {
        lastReason = `http_${res.status}`;
        console.log(JSON.stringify({ stage: "explain_upstream", model, status: res.status }));
        break;
      }
      if (res.kind === "no_tool") {
        lastReason = "no_tool_call";
        console.log(JSON.stringify({ stage: "explain_no_tool", model }));
        break;
      }
      const v = validateExplanation(res.args, input, docs);
      if (v.ok) {
        const vr = await verifySources(v.sections!, fetchPageText, docs);
        if (requireSources(v.sections!) === 0) {
          console.log(JSON.stringify({ stage: "explain_no_sources", model, attempts }));
          return json({ ok: false, kind: "explain", reason: "no_sources", attempts });
        }
        console.log(JSON.stringify({
          stage: "explain_ok",
          model,
          sections: v.sections!.length,
          docs: docs.length,
          sources: vr.total,
          verified: vr.verified,
          attempts,
          ms: Date.now() - started,
        }));
        return json({
          ok: true,
          kind: "explain",
          model,
          sections: v.sections,
          docs: docs.length,
          verified: vr.verified,
          sources: vr.total,
          attempts,
        });
      }
      lastReason = "validation_failed";
      lastErrors = v.errors;
      console.log(JSON.stringify({ stage: "explain_invalid", model, round, errors: v.errors }));
      if (round === 0) {
        messages = [
          ...base,
          res.assistant!,
          {
            role: "tool",
            tool_call_id: res.toolCallId,
            content: "校验没通过，请修正后重新调用 propose_explanation：\n- " + v.errors.join("\n- "),
          },
        ];
      }
    }
    if (lastReason === "validation_failed") break;
  }
  return json({ ok: false, kind: "explain", reason: lastReason, errors: lastErrors, attempts });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json({ ok: false, reason: "method_not_allowed" }, 405);

  const ip =
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ?? "unknown";
  if (rateLimited(ip)) {
    return json({ error: "问得太勤了，歇一分钟再试" }, 429);
  }
  if (!OPENROUTER_API_KEY) {
    return json({ error: "服务还没配好，暂时用不了" }, 500);
  }

  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ ok: false, reason: "bad_json" }, 400); }
  // 建议通道是独立请求类型，与记账通道共用限速与钥匙检查（都在上方）
  if (body.kind === "suggest") return await handleSuggest(body, ip);
  if (body.kind === "explain") return await handleExplain(body, ip);
  const ctx = cleanContext(body);
  const history = cleanHistory(body.messages);
  if (!ctx || history.length === 0 || history[history.length - 1].role !== "user") {
    return json({ ok: false, reason: "bad_request" }, 400);
  }

  // 只打计数日志，绝不记录用户原话
  console.log(JSON.stringify({
    stage: "call",
    ip,
    turns: history.length,
    lastLen: String(history[history.length - 1].content ?? "").length,
  }));

  const base: Msg[] = [{ role: "system", content: buildSystemPrompt(ctx) }, ...history];
  let lastReason = "upstream_failed";
  let lastErrors: string[] | undefined;
  let attempts = 0;

  for (const model of MODELS) {
    let messages = base;
    // 每条模型线：首调＋校验失败回喂重试 1 次
    for (let round = 0; round < 2; round++) {
      attempts++;
      const res = await callModel(model, messages, toolFor(ctx), TOOL_NAME);
      if (res.kind === "http_error") {
        lastReason = `http_${res.status}`;
        console.log(JSON.stringify({ stage: "upstream", model, status: res.status, detail: res.detail }));
        break; // 上游错：换下一条模型线
      }
      if (res.kind === "no_tool") {
        lastReason = "no_tool_call";
        console.log(JSON.stringify({ stage: "no_tool", model }));
        break; // tool_choice 强制下仍不调 → 这条线不可靠，换线
      }
      const v = validateArgs(
        res.args,
        ctx,
        String(history[history.length - 1].content ?? ""),
        history as unknown as { role: string; content: string }[],
      );
      if (v.ok) {
        console.log(JSON.stringify({ stage: "ok", model, action: v.action, attempts }));
        return json({
          ok: true,
          model,
          action: v.action,
          reply: v.reply ?? "",
          proposal: v.proposal ?? null,
          attempts,
        });
      }
      lastReason = "validation_failed";
      lastErrors = v.errors;
      console.log(JSON.stringify({ stage: "invalid", model, round, errors: v.errors }));
      // 确定性语义校验（篇名锁定/遍数出处）回喂重试后仍犯：不再硬凑，
      // 按校验器给的 fallback 改出 clarify（fail-closed，绝不落错账）。
      if (round === 1 && v.fallback) {
        console.log(JSON.stringify({ stage: "fallback_clarify", model, attempts }));
        return json({
          ok: true,
          model,
          action: v.fallback.action,
          reply: v.fallback.reply,
          proposal: null,
          attempts,
        });
      }
      if (round === 0) {
        messages = [
          ...base,
          res.assistant!,
          {
            role: "tool",
            tool_call_id: res.toolCallId,
            content: "校验没通过，请修正后重新调用 propose_pass_action：\n- " + v.errors.join("\n- "),
          },
        ];
      }
    }
    // 校验连续两次不过：fail-closed，不再换线硬凑
    if (lastReason === "validation_failed") break;
  }

  return json({ ok: false, reason: lastReason, errors: lastErrors, attempts });
});

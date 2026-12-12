// explain.ts — shixi-chat「解读通道」（kind="explain"）的契约与纯逻辑：
// 选句「查询 · 问 AI」把一段原文＋快捷项（字词解释/白话翻译/出处背景/历代怎么讲，
// 可多选）＋可选的一句问题发来；模型联网检索后经 strict tool calling
// （propose_explanation）按快捷项分节、每节若干「点」交回，每一点可带出处。
//
// 出处纪律（用户 2026-12-12 定）：每一点能标出处就标在文字里，名家注本优先；
// 出处要能点开核对。所以本通道对出处做服务端核实：引文必须真的出现在它给的网页里
// （抓网页、去掉标签与标点后做子串比对），对上了才标 verified=true；对不上、没网址、
// 抓不到都标 false——App 把未核实的出处显示成灰字「未核实」，不冒充名家。
// 本文件不做网络请求：抓网页由调用方传入 fetchText，便于 node 测试。

export const EXPLAIN_TOOL_NAME = "propose_explanation";
export const EXPLAIN_CHIPS = ["字词解释", "白话翻译", "出处背景", "历代怎么讲"] as const;
export const ASK_CHIP = "你问";
export const FOLLOWUP_CHIP = "追问";
export const MAX_TEXT = 800;
export const MAX_ASK = 300;
export const MAX_PRIOR = 3000;
export const MAX_POINTS = 8;
export const MAX_POINT_TEXT = 400;
export const MAX_VERIFY_URLS = 6;

const SOURCE_SCHEMA = {
  type: ["object", "null"],
  additionalProperties: false,
  required: ["author", "work", "locator", "quote", "url"],
  properties: {
    author: { type: "string", description: "注者或作者，如 朱熹、何晏、杨伯峻、司马迁" },
    work: { type: "string", description: "书名，不带书名号，如 论语集注、史记" },
    locator: { type: "string", description: "篇章位置，如 子罕第九、孔子世家；不知道填空串" },
    quote: { type: "string", description: "从 url 那个网页上逐字照抄的引文原句（30 字以内为宜）" },
    url: { type: "string", description: "引文所在网页的完整网址（必须来自联网检索结果）" },
  },
};

export const EXPLAIN_PARAMETERS_SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["sections"],
  properties: {
    sections: {
      type: "array",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["chip", "points"],
        properties: {
          chip: { type: "string", description: "这一节对应的快捷项名，或 你问 / 追问" },
          points: {
            type: "array",
            items: {
              type: "object",
              additionalProperties: false,
              required: ["text", "source"],
              properties: {
                text: { type: "string", description: "这一点的内容，简体中文，一两句话" },
                source: SOURCE_SCHEMA,
              },
            },
          },
        },
      },
    },
  },
};

export const EXPLAIN_TOOL = {
  type: "function",
  function: {
    name: EXPLAIN_TOOL_NAME,
    description: "把对这段古文的解读按快捷项分节交回；每一点能找到出处就附上出处（引文须逐字来自所给网页）。",
    strict: true,
    parameters: EXPLAIN_PARAMETERS_SCHEMA,
  },
};

export interface ExplainInput {
  text: string;
  book: string;
  chapter: string;
  chips: string[];
  ask: string;
  followup: string;
  prior: string;
}

function clip(v: unknown, max: number): string {
  if (typeof v !== "string") return "";
  return Array.from(v.trim()).slice(0, max).join("");
}

/** 清洗入参；原文为空或（非追问时）既无快捷项又无问题 → null（坏请求） */
export function cleanExplainInput(b: Record<string, unknown>): ExplainInput | null {
  const text = clip(b.text, MAX_TEXT);
  if (!text) return null;
  const raw = Array.isArray(b.chips) ? b.chips : [];
  const chips = EXPLAIN_CHIPS.filter((c) => raw.includes(c));
  const ask = clip(b.ask, MAX_ASK);
  const followup = clip(b.followup, MAX_ASK);
  if (!followup && chips.length === 0 && !ask) return null;
  return {
    text,
    book: clip(b.book, 100),
    chapter: clip(b.chapter, 100),
    chips,
    ask,
    followup,
    prior: followup ? clip(b.prior, MAX_PRIOR) : "",
  };
}

/** 这次请求应当交回哪几节（顺序即显示顺序） */
export function expectedChips(input: ExplainInput): string[] {
  if (input.followup) return [FOLLOWUP_CHIP];
  const out: string[] = [...input.chips];
  if (input.ask) out.push(ASK_CHIP);
  return out;
}

const CHIP_GUIDE: Record<string, string> = {
  "字词解释": "挑出难懂、易误解的字词逐个解释（一字一词一点），通假、古今义不同的要点明；能引历代注本的训释就引。",
  "白话翻译": "给出通顺准确的白话译文，一般一点即可；采用某家译本时标出处，自己翻译就不标。",
  "出处背景": "这段话在书中的位置、说话的场合与前因后果；史实尽量引原始文献（正史、原典）。",
  "历代怎么讲": "列举历代有代表性的解说（汉唐古注、宋儒、清儒、近现代学者），每家一点，分歧处讲清。",
};

/** 系统提示词：判断与纪律；数据段（原文、篇名、问题）拼在后面 */
export function buildExplainPrompt(input: ExplainInput): string {
  const lines: string[] = [];
  lines.push("你是弦歌（时习）的古文解读助手。用户在读一段经典原文，请联网检索后，用 propose_explanation 交回解读。");
  lines.push("出处纪律（最要紧）：");
  lines.push("1. 每一点能找到出处就附 source；出处优先级：历代注本（如何晏《论语集解》、皇侃《论语义疏》、朱熹《论语集注》、刘宝楠《论语正义》、程树德《论语集释》、杨伯峻《论语译注》等）＞正史与原典＞一般网页。");
  lines.push("2. source.quote 必须从 source.url 那个网页上逐字照抄（繁简、标点照原页），服务器会去那个网页核对，对不上会被标成「未核实」。");
  lines.push("3. 找不到可靠出处就把 source 设为 null，绝不编造书名、篇名、引文或网址。");
  lines.push("写法：text 用简体中文，每点一两句话，平实准确，不说空话套话；不要在 text 里再写「——某某」，出处只放在 source 里。");
  const exp = expectedChips(input);
  if (input.followup) {
    lines.push(`这是追问：只交回一节，chip 填「${FOLLOWUP_CHIP}」，针对追问作答，可参考此前的解读但不要重复它。`);
  } else {
    lines.push(`请按这个顺序交回 ${exp.length} 节，chip 分别填：${exp.join("、")}。每节 1–${MAX_POINTS} 点。`);
    for (const c of input.chips) lines.push(`- ${c}：${CHIP_GUIDE[c]}`);
    if (input.ask) lines.push(`- ${ASK_CHIP}：回答用户的问题。`);
  }
  lines.push("");
  lines.push(`书：${input.book || "（未知）"}　篇：${input.chapter || "（未知）"}`);
  lines.push(`原文：${input.text}`);
  if (input.ask) lines.push(`用户的问题：${input.ask}`);
  if (input.followup) {
    lines.push(`此前的解读：\n${input.prior}`);
    lines.push(`追问：${input.followup}`);
  }
  return lines.join("\n");
}

export interface ExplainSource {
  author: string;
  work: string;
  locator: string;
  quote: string;
  url: string;
  verified: boolean;
}

export interface ExplainPoint {
  text: string;
  source: ExplainSource | null;
}

export interface ExplainSection {
  chip: string;
  title: string;
  points: ExplainPoint[];
}

export interface ExplainValidateResult {
  ok: boolean;
  errors: string[];
  sections?: ExplainSection[];
}

/** 校验并规整模型交回的参数（核实前；verified 一律先置 false） */
export function validateExplanation(raw: unknown, input: ExplainInput): ExplainValidateResult {
  const errors: string[] = [];
  if (typeof raw !== "object" || raw === null) return { ok: false, errors: ["参数不是对象"] };
  const secs = (raw as Record<string, unknown>).sections;
  if (!Array.isArray(secs)) return { ok: false, errors: ["sections 不是数组"] };
  const exp = expectedChips(input);
  const byChip = new Map<string, ExplainSection>();
  for (const s of secs) {
    if (typeof s !== "object" || s === null) { errors.push("某节不是对象"); continue; }
    const o = s as Record<string, unknown>;
    const chip = typeof o.chip === "string" ? o.chip.trim() : "";
    if (!exp.includes(chip)) { errors.push(`多出了没要求的一节「${chip}」`); continue; }
    if (byChip.has(chip)) { errors.push(`「${chip}」重复了`); continue; }
    const pts = Array.isArray(o.points) ? o.points : [];
    if (pts.length === 0) { errors.push(`「${chip}」没有内容`); continue; }
    if (pts.length > MAX_POINTS) errors.push(`「${chip}」超过 ${MAX_POINTS} 点`);
    const points: ExplainPoint[] = [];
    for (const p of pts.slice(0, MAX_POINTS)) {
      if (typeof p !== "object" || p === null) { errors.push(`「${chip}」里有一点不是对象`); continue; }
      const po = p as Record<string, unknown>;
      const text = clip(po.text, MAX_POINT_TEXT);
      if (!text) { errors.push(`「${chip}」里有一点是空的`); continue; }
      let source: ExplainSource | null = null;
      if (po.source && typeof po.source === "object") {
        const so = po.source as Record<string, unknown>;
        const author = clip(so.author, 40), work = clip(so.work, 60).replace(/^《|》$/g, "");
        if (author || work) {
          const url = clip(so.url, 500);
          source = {
            author,
            work,
            locator: clip(so.locator, 80),
            quote: clip(so.quote, 400),
            url: /^https?:\/\//.test(url) ? url : "",
            verified: false,
          };
        }
      }
      points.push({ text, source });
    }
    if (points.length) {
      const title = chip === ASK_CHIP ? `你问：${input.ask}`
        : chip === FOLLOWUP_CHIP ? `追问：${input.followup}` : chip;
      byChip.set(chip, { chip, title, points });
    }
  }
  for (const c of exp) if (!byChip.has(c)) errors.push(`缺了「${c}」这一节`);
  if (errors.length) return { ok: false, errors };
  return { ok: true, errors: [], sections: exp.map((c) => byChip.get(c)!) };
}

/** 比对用的规整：去 HTML 标签与实体、去空白与标点，只留文字 */
export function normalizeForMatch(s: string): string {
  return s
    .replace(/<script[\s\S]*?<\/script>/gi, "")
    .replace(/<style[\s\S]*?<\/style>/gi, "")
    .replace(/<[^>]+>/g, "")
    .replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(parseInt(d, 10)))
    .replace(/&#x([0-9a-f]+);/gi, (_, h) => String.fromCodePoint(parseInt(h, 16)))
    .replace(/&[a-z]+;/gi, "")
    .replace(/[\s\p{P}\p{S}]/gu, "");
}

/** 引文至少几个字才拿去核对（太短的子串比对没有意义） */
export const MIN_QUOTE = 4;

/**
 * 逐条核实出处：按网址去重、至多抓 MAX_VERIFY_URLS 个网页（并发），
 * 引文规整后是网页规整后的子串 → verified=true。抓不到、对不上、太短都为 false。
 * 原地改写 sections 里的 verified，返回核实数/出处数。
 */
export async function verifySources(
  sections: ExplainSection[],
  fetchText: (url: string) => Promise<string | null>,
): Promise<{ verified: number; total: number }> {
  const sources: ExplainSource[] = [];
  for (const s of sections) for (const p of s.points) if (p.source) sources.push(p.source);
  const urls: string[] = [];
  for (const src of sources) {
    if (src.url && normalizeForMatch(src.quote).length >= MIN_QUOTE && !urls.includes(src.url)) {
      urls.push(src.url);
    }
  }
  const pages = new Map<string, string>();
  await Promise.all(urls.slice(0, MAX_VERIFY_URLS).map(async (u) => {
    try {
      const t = await fetchText(u);
      if (t) pages.set(u, normalizeForMatch(t));
    } catch { /* 抓不到＝不核实 */ }
  }));
  let verified = 0;
  for (const src of sources) {
    const q = normalizeForMatch(src.quote);
    const page = src.url ? pages.get(src.url) : undefined;
    src.verified = !!page && q.length >= MIN_QUOTE && page.includes(q);
    if (src.verified) verified++;
  }
  return { verified, total: sources.length };
}

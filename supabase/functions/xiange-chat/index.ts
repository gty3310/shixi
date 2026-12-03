// xiange-chat — 弦歌 App「AI 记遍数」的云端解析函数（Supabase Edge Function）
//
// 设计：docs/ai-chat-bubble/DESIGN.md §3。本函数只做一件事：把用户一句
// 记遍数的话翻成结构化记账操作 JSON（三态：ok / clarify / unparsable）。
// 它不聊天、不连数据库、不读 service_role——平台自动注入的其他环境变量
// 一律不碰；手里只有一把钥匙 OPENROUTER_API_KEY（项目级 Secrets）。
//
// Secrets / 环境变量：
//   OPENROUTER_API_KEY  必需，唯一钥匙（与知行同账号、同一个 key）
//   XIANGE_CHAT_MODEL   可选，默认 qwen/qwen3-32b（知行解析任务线先例）
//   XIANGE_RATE_PER_MIN 可选，默认 10
//   XIANGE_RATE_PER_DAY 可选，默认 100
//
// 限速强度如实说明：Edge Function 是无状态多实例，本函数的内存计数只是
// best-effort——挡得住随手滥用，挡不住分布式硬刷。硬闸在 OpenRouter
// 后台给这把 key 设的月度消费上限（部署清单里列明，见 DESIGN.md §6）。
// 本函数不写任何数据库存计数，也不在日志里记录用户原话（只打计数）。

const OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions";
const DEFAULT_MODEL = "qwen/qwen3-32b";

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

// ---------- 限速（best-effort，内存滑动窗口） ----------
const rateHits = new Map<string, number[]>();
const RATE_PER_MIN = parseInt(Deno.env.get("XIANGE_RATE_PER_MIN") ?? "10");
const RATE_PER_DAY = parseInt(Deno.env.get("XIANGE_RATE_PER_DAY") ?? "100");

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

// ---------- 固定系统提示词（不随请求变，DESIGN.md §3） ----------
const SYSTEM_PROMPT = `你是诵读记账解析器，只把用户的话翻成记账操作 JSON，不聊天、不解释、不输出 JSON 以外的任何字符。

输出只能是以下三种 JSON 之一：
{"status":"ok","ops":[{"bookId":"...","scope":"chapter"|"book","chapterIndex":0,"date":"YYYY-MM-DD","mode":"delta"|"set","value":整数}]}
{"status":"clarify","question":"具体问到缺哪一项的反问"}
{"status":"unparsable","message":"一句大白话说明，带一个记账说法示例"}

规则：
1. 只依据请求 catalog 里有的书与篇做映射；篇名简繁互认（陽貨＝阳货）；「第 N 篇/节」按 catalog 顺序从 1 数起；「最后一篇」是该书末篇；书没说时先用 stickyBookId 与 context，再不行反问。大学/中庸口头说的「节/章」与「篇」同义。
2. 数字：中文数字（一、两、十一、二十一）与阿拉伯数字都转整数；没说遍数默认 1；模糊量词（几遍、好几遍）必须反问。
3. 动作：「读了/加/再记」＝delta 正数；「减/多记了/记多了」＝delta 负数；「改成/其实是/应该是 N 遍」＝set（仅单篇）；整本说 set 时反问。遍数只能是整数，半遍记不了→反问。
4. 日期：没说＝请求里的 today；昨天/前天按 today 推算成 ISO 日期写进 op 的 date；更早或含糊（前几天）→反问。date 不得晚于 today、不得早于 today 减 2 天。
5. 一句多事拆成多条 ops；任一部分拿不准，整单输出 clarify，问题要具体（问到书、篇、数哪一项缺什么），不出半张卡。
6. 与记账无关的话（问天气、闲聊、让写文章）一律 unparsable，并给一句记账说法示例，如「可以像这样说：《论语》陽貨加两遍」。
7. value 约束：delta 为非零整数，范围 -99..999；set 为 0..999 且只用于单篇。`;

// ---------- 响应校验（与 App 侧 AiPassPlanner 同口径，双边校验） ----------
interface CatalogBook {
  bookId: string;
  chapters: { index: number }[];
}

function validate(parsed: any, catalog: CatalogBook[], today: string): boolean {
  if (!parsed || typeof parsed !== "object") return false;
  if (parsed.status === "clarify") {
    return typeof parsed.question === "string" && parsed.question.length > 0;
  }
  if (parsed.status === "unparsable") return true;
  if (parsed.status !== "ok") return false;
  if (!Array.isArray(parsed.ops) || parsed.ops.length === 0) return false;
  const todayMs = Date.parse(today);
  const earliest = todayMs - 2 * 24 * 3600 * 1000;
  for (const op of parsed.ops) {
    const book = catalog.find((b) => b.bookId === op.bookId);
    if (!book) return false;
    if (op.scope !== "chapter" && op.scope !== "book") return false;
    if (op.scope === "chapter") {
      if (!Number.isInteger(op.chapterIndex)) return false;
      if (op.chapterIndex < 0 || op.chapterIndex >= book.chapters.length) {
        return false;
      }
    }
    if (op.mode !== "delta" && op.mode !== "set") return false;
    if (op.mode === "set" && op.scope === "book") return false;
    if (!Number.isInteger(op.value)) return false;
    if (op.mode === "set" && (op.value < 0 || op.value > 999)) return false;
    if (
      op.mode === "delta" &&
      (op.value === 0 || op.value < -99 || op.value > 999)
    ) return false;
    const d = Date.parse(op.date);
    if (isNaN(d) || d > todayMs || d < earliest) return false;
  }
  return true;
}

async function callModel(apiKey: string, model: string, payload: unknown) {
  const resp = await fetch(OPENROUTER_URL, {
    method: "POST",
    headers: {
      "Authorization": `Bearer ${apiKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      model,
      temperature: 0,
      // 与知行守卫终判同口径：供应商可传数据、不许留存训练
      provider: { data_collection: "deny" },
      response_format: { type: "json_object" },
      messages: [
        { role: "system", content: SYSTEM_PROMPT },
        { role: "user", content: JSON.stringify(payload) },
      ],
    }),
  });
  if (!resp.ok) throw new Error(`upstream ${resp.status}`);
  const data = await resp.json();
  const content = data?.choices?.[0]?.message?.content;
  if (typeof content !== "string") throw new Error("upstream empty");
  return JSON.parse(content);
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json({ error: "只接受 POST" }, 405);

  const ip =
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ?? "unknown";
  if (rateLimited(ip)) {
    return json({ error: "问得太勤了，歇一分钟再试" }, 429);
  }

  const apiKey = Deno.env.get("OPENROUTER_API_KEY");
  if (!apiKey) return json({ error: "服务还没配好，暂时用不了" }, 500);
  const model = Deno.env.get("XIANGE_CHAT_MODEL") ?? DEFAULT_MODEL;

  let payload: any;
  try {
    payload = await req.json();
  } catch {
    return json({ error: "请求格式不对" }, 400);
  }
  if (
    !payload || typeof payload.text !== "string" || !payload.today ||
    !Array.isArray(payload.catalog)
  ) {
    return json({ error: "请求缺东西" }, 400);
  }

  // 只打计数日志，绝不记录用户原话
  console.log(`xiange-chat call ip=${ip} len=${payload.text.length}`);

  try {
    let parsed = await callModel(apiKey, model, payload);
    if (!validate(parsed, payload.catalog, payload.today)) {
      // 校验不过自动重试一次（同模型重问），仍不过回 unparsable
      parsed = await callModel(apiKey, model, payload);
      if (!validate(parsed, payload.catalog, payload.today)) {
        return json({
          status: "unparsable",
          message:
            "这句我没听出要记哪本书哪一篇，可以像这样说：《论语》陽貨加两遍",
        });
      }
    }
    if (parsed.status === "unparsable" && !parsed.message) {
      parsed.message =
        "这句我没听出要记哪本书哪一篇，可以像这样说：《论语》陽貨加两遍";
    }
    return json(parsed);
  } catch (_e) {
    return json({ error: "服务暂时不可用，过一会儿再试" }, 502);
  }
});

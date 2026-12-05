// 弦歌（时习）· AI 记遍数结构合同（单一真源）
//
// 依据 docs/ai-chat-bubble/DESIGN-V2.md §2、§3：v1 的「正文 JSON 三态」改为
// 一个 strict tool（propose_pass_action），由约束解码保证字段/类型/枚举合规；
// 目录不下发真实 bookId，只给临时序号 bookRef／chapterRef（chapterRef 全目录
// 统一递增），模型只能回填序号，编造书名/篇名在协议层不可能发生；App 收到
// 后再映射回 bookId／chapterIndex；校验（含业务规则）在这里做一遍，失败回喂
// 模型重试一次，仍失败 fail-closed。
//
// 本文件零依赖（纯 TS、只用可擦除语法），Deno 与 Node（--experimental-strip-types）
// 都能直接跑，单测见 contract.test.ts。落地形态与知行 task-agent 的 contract.ts
// 一致（「一份 JSON Schema + 手写校验」，功能等价、无额外依赖）。
//
// 同一份合同的另一半在 App 侧：AiPassPlanner（字段口径、序号映射、日期窗口、
// 数值范围、set→delta 换算）。改这里的字段规则时务必同步改那边，否则会出现
// 「函数说合规、App 说不合规」的静默退回。

export const TOOL_NAME = "propose_pass_action";

export const ACTIONS = ["record", "clarify", "show_list", "none"] as const;
export const OPS_MAX = 20;

const nullable = (t: string) => ({ type: [t, "null"] });

const opSchema = {
  type: "object",
  additionalProperties: false,
  required: ["bookRef", "scope", "chapterRef", "date", "mode", "value"],
  properties: {
    bookRef: { type: "integer", description: "书的临时序号，只能从请求下发的目录里选" },
    scope: { type: "string", enum: ["chapter", "book"], description: "chapter=单篇；book=整本（该书每一篇同增减）" },
    chapterRef: { ...nullable("integer"), description: "篇的临时序号，只能从目录里选且必须属于 bookRef 那本书；scope=book 时填 null" },
    date: { type: "string", description: "记账日期 YYYY-MM-DD，只能是 today、昨天或前天" },
    mode: { type: "string", enum: ["delta", "set"], description: "delta=相对增减；set=改成 N 遍（仅单篇，整本禁用）" },
    value: { type: "integer", description: "delta 为非零整数 -99..999；set 为 0..999" },
  },
};

/** strict tool 的参数 schema：全字段 required＋additionalProperties:false，可选项用 null。 */
export const PARAMETERS_SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["action", "reply", "ops", "listKind", "bookRef"],
  properties: {
    action: {
      type: "string",
      enum: [...ACTIONS],
      description: "record=这句话能确定地翻成记账操作，出确认卡；clarify=缺遍数/日期等关键信息，reply 里文字反问；show_list=缺哪本书或哪一篇、需要用户从清单里点选，出清单卡；none=这句话不是记账（如闲聊、问天气）",
    },
    reply: { type: "string", description: "给用户看的一句话：交代你要做什么；clarify 时写具体的反问（问清缺的是书、篇、数哪一项）；不复述 ops 字段" },
    ops: {
      type: ["array", "null"],
      description: "只在 record 时给，一句多事可多条；其余 action 填 null",
      items: opSchema,
    },
    listKind: {
      type: ["string", "null"],
      enum: ["book", "chapter", null],
      description: "只在 show_list 时给：book=摆书目清单让用户选书；chapter=摆某本书的篇目清单让用户选篇；其余 action 填 null",
    },
    bookRef: {
      ...nullable("integer"),
      description: "只在 show_list 且 listKind=chapter 时给：摆哪本书的篇目，只能从目录里选；其余情况填 null",
    },
  },
};

export const TOOL = {
  type: "function",
  function: {
    name: TOOL_NAME,
    description: "把用户这句话变成一个记遍数提案（记账/反问/摆清单），或判定不是记账（none）。提案要用户在确认卡上点「确认记账」才落账。",
    strict: true,
    parameters: PARAMETERS_SCHEMA,
  },
};

// ---------------- 请求上下文 ----------------

export interface CatalogChapter {
  chapterRef: number;
  title: string;
}

export interface CatalogBook {
  bookRef: number;
  title: string;
  chapters: CatalogChapter[];
}

export interface ChatContext {
  books: CatalogBook[];
  stickyBookRef: number | null;
  today: string; // YYYY-MM-DD
}

/** 短规矩（只讲判断，字段含义已在 schema description 里）＋带序号的目录清单。 */
export function buildSystemPrompt(ctx: ChatContext): string {
  const lines: string[] = [];
  lines.push("你是弦歌（时习）的记遍数助手。你只做一件事：把用户最后一句话变成一次 propose_pass_action 调用。");
  lines.push(`今天是 ${ctx.today}。日期只认今天、昨天、前天；说「昨天」「前天」时按今天换算成 YYYY-MM-DD 写进 op 的 date，没说日期就是今天。`);
  lines.push("判断规则：");
  lines.push("1. 能确定地翻成记账操作（哪本书、哪篇或整本、多少遍、哪天都定得下来）→ record，ops 给全；一句多事拆成多条 ops。");
  lines.push("2. 缺关键信息、且用一句话问清最快（没说遍数、日期含糊或超出三天、整本说要改成 N 遍）→ clarify，reply 里具体问到缺哪一项。");
  lines.push("3. 缺的是哪本书或哪一篇、篇名对不上目录、或用户明说要看清单 → show_list：缺书给 listKind=book；已知是哪本书、缺篇给 listKind=chapter 并填那本书的 bookRef。");
  lines.push("4. 与记账无关（闲聊、问天气、让写文章）→ none，reply 里一句话说明这里是记遍数的地方，并给一个说法示例。");
  lines.push("5. 数字：中文数字（一、两、十一、二十一）转整数；没说遍数默认 1；模糊量词（几遍、好几遍）不许猜，走 clarify。遍数只能是整数，半遍记不了，走 clarify。");
  lines.push("6. 动作：读了/加/再记＝delta 正数；减/多记了/记多了＝delta 负数；改成/其实是/应该是 N 遍＝set（只许单篇，整本说 set 走 clarify）。");
  lines.push("7. 篇名简繁互认（陽貨＝阳货）；「第 N 篇/节」按下面目录的顺序从 1 数起；「最后一篇」是该书末篇；大学/中庸口头说的「节/章」与「篇」同义。");
  lines.push("8. 任一部分拿不准，整单走 clarify 或 show_list，不出半张卡。reply 只写一句话，不复述 ops 字段。");
  const sticky = ctx.books.find((b) => b.bookRef === ctx.stickyBookRef);
  if (sticky) {
    lines.push(`用户没说哪本书时，先考虑书${sticky.bookRef}《${sticky.title}》（他刚才在看的那本），再结合对话上下文；还定不下走 show_list 或 clarify。`);
  }
  lines.push("目录（序号是唯一指代，只能从这里选；bookRef 选书、chapterRef 选篇）：");
  if (ctx.books.length === 0) {
    lines.push("（目录为空）");
  } else {
    for (const b of ctx.books) {
      const chs = b.chapters.map((c) => `${c.chapterRef}.${c.title}`).join("、");
      lines.push(`书${b.bookRef}《${b.title}》全${b.chapters.length}篇：${chs}`);
    }
  }
  return lines.join("\n");
}

// ---------------- 校验 ----------------

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

type Obj = Record<string, unknown>;
const isObj = (v: unknown): v is Obj => typeof v === "object" && v !== null && !Array.isArray(v);
const isInt = (v: unknown): v is number => typeof v === "number" && Number.isInteger(v);

export interface ValidateResult {
  ok: boolean;
  errors: string[];
  /** 校验通过后的提案（仍是序号形态，App 侧再映射）：record 带 ops，show_list 带 listKind/bookRef，其余为 null。 */
  proposal?: Obj | null;
  action?: string;
  reply?: string;
}

function checkOp(errs: string[], path: string, o: unknown, ctx: ChatContext): Obj | null {
  if (!isObj(o)) { errs.push(`${path} 必须是对象`); return null; }
  const book = ctx.books.find((b) => b.bookRef === o.bookRef);
  if (!isInt(o.bookRef) || !book) {
    errs.push(`${path}.bookRef 必须是目录里的书序号（可选：${ctx.books.map((b) => b.bookRef).join("、") || "目录为空"}）`);
    return null;
  }
  const scope = o.scope;
  if (scope !== "chapter" && scope !== "book") {
    errs.push(`${path}.scope 只能是 chapter/book`);
    return null;
  }
  let chapterRef: number | null = null;
  if (scope === "chapter") {
    if (!isInt(o.chapterRef) || !book.chapters.some((c) => c.chapterRef === o.chapterRef)) {
      errs.push(`${path}.chapterRef 必须是书${book.bookRef}《${book.title}》目录里的篇序号`);
      return null;
    }
    chapterRef = o.chapterRef as number;
  } else if (o.chapterRef !== null && o.chapterRef !== undefined) {
    errs.push(`${path}.scope=book 时 chapterRef 必须填 null`);
    return null;
  }
  const mode = o.mode;
  if (mode !== "delta" && mode !== "set") {
    errs.push(`${path}.mode 只能是 delta/set`);
    return null;
  }
  if (mode === "set" && scope === "book") {
    errs.push(`${path} 整本不许 set（改成 N 遍只许单篇），这种情况应走 clarify`);
    return null;
  }
  if (!isInt(o.value)) {
    errs.push(`${path}.value 必须是整数`);
    return null;
  }
  const value = o.value as number;
  if (mode === "delta" && (value === 0 || value < -99 || value > 999)) {
    errs.push(`${path}.value 在 delta 时必须是非零整数 -99..999`);
    return null;
  }
  if (mode === "set" && (value < 0 || value > 999)) {
    errs.push(`${path}.value 在 set 时必须是 0..999`);
    return null;
  }
  if (typeof o.date !== "string" || !DATE_RE.test(o.date)) {
    errs.push(`${path}.date 必须是 YYYY-MM-DD`);
    return null;
  }
  const d = Date.parse(o.date as string);
  const todayMs = Date.parse(ctx.today);
  if (isNaN(d) || d > todayMs || d < todayMs - 2 * 24 * 3600 * 1000) {
    errs.push(`${path}.date 只能是今天、昨天或前天（今天是 ${ctx.today}）`);
    return null;
  }
  return { bookRef: book.bookRef, scope, chapterRef, date: o.date, mode, value };
}

/** 校验模型回填的 tool arguments（结构＋业务规则），通过则产出序号形态提案。 */
export function validateArgs(raw: unknown, ctx: ChatContext): ValidateResult {
  if (!isObj(raw)) return { ok: false, errors: ["参数必须是 JSON 对象"] };
  const a = raw;
  const action = a.action;
  if (!(ACTIONS as readonly unknown[]).includes(action)) {
    return { ok: false, errors: [`action 只能是 ${ACTIONS.join("/")}`] };
  }
  const reply = typeof a.reply === "string" ? a.reply.trim() : "";
  if (action === "none") return { ok: true, errors: [], action: "none", reply, proposal: null };
  if (action === "clarify") {
    if (!reply) return { ok: false, errors: ["clarify 必须在 reply 里写一句具体的反问"] };
    return { ok: true, errors: [], action: "clarify", reply, proposal: null };
  }
  if (action === "show_list") {
    const kind = a.listKind;
    if (kind !== "book" && kind !== "chapter") {
      return { ok: false, errors: ["show_list 必须给 listKind（book/chapter）"] };
    }
    if (kind === "book") {
      return { ok: true, errors: [], action: "show_list", reply, proposal: { listKind: "book", bookRef: null } };
    }
    const book = ctx.books.find((b) => b.bookRef === a.bookRef);
    if (!isInt(a.bookRef) || !book) {
      return { ok: false, errors: ["show_list 且 listKind=chapter 时 bookRef 必须是目录里的书序号"] };
    }
    return { ok: true, errors: [], action: "show_list", reply, proposal: { listKind: "chapter", bookRef: book.bookRef } };
  }
  // record
  const opsRaw = a.ops;
  if (!Array.isArray(opsRaw) || opsRaw.length === 0) {
    return { ok: false, errors: ["record 必须给非空的 ops 数组"] };
  }
  if (opsRaw.length > OPS_MAX) {
    return { ok: false, errors: [`record 一次最多 ${OPS_MAX} 条 ops`] };
  }
  const errs: string[] = [];
  const ops: Obj[] = [];
  opsRaw.forEach((o, i) => {
    const v = checkOp(errs, `ops[${i}]`, o, ctx);
    if (v) ops.push(v);
  });
  if (errs.length) return { ok: false, errors: errs };
  return { ok: true, errors: [], action: "record", reply, proposal: { ops } };
}

/** 解析 tool arguments 字符串：先原样解，解不开再剥代码围栏/首尾杂字取第一个平衡对象。 */
export function parseArgs(s: unknown): unknown {
  if (isObj(s)) return s;
  if (typeof s !== "string") return null;
  try { return JSON.parse(s); } catch { /* fallthrough */ }
  const start = s.indexOf("{");
  const end = s.lastIndexOf("}");
  if (start < 0 || end <= start) return null;
  try { return JSON.parse(s.slice(start, end + 1)); } catch { return null; }
}

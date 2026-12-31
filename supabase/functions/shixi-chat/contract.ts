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
    value: { type: "integer", description: "delta 为非零整数 -999..999；set 为 0..999" },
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

// ---------------- 播放列表动作（v1.51.0） ----------------
//
// 只对请求里声明 features 含 "playlist" 的 App 开放：旧版不认得这个动作，
// 给了它只会显示「服务回的东西不对劲」，所以旧版请求的工具与提示词一字不变。

export const PLAYLIST_ACTION = "make_playlist";
export const PLAYLIST_TIMES_MAX = 99;
const PLAYLIST_ORDERS = ["per_chapter", "rounds"];

const playlistSchema = {
  type: ["object", "null"],
  additionalProperties: false,
  required: ["bookRef", "fromChapterRef", "toChapterRef", "times", "order"],
  properties: {
    bookRef: { type: "integer", description: "书的临时序号，只能从目录里选" },
    fromChapterRef: { type: "integer", description: "起始篇的临时序号，必须属于 bookRef 那本书" },
    toChapterRef: { type: "integer", description: "结束篇的临时序号（含），同一本书；只读一篇时与起始相同" },
    times: { type: "integer", description: "每篇读几遍 1..99，必须出自原话" },
    order: {
      type: "string",
      enum: PLAYLIST_ORDERS,
      description: "per_chapter=一篇连读几遍再下一篇（默认）；rounds=全部读完一遍再来下一轮",
    },
  },
};

/** 认得「几段」的 App 拿到的提案形状：起止篇换成 ranges，每段自带书，可以跨书。 */
const playlistRangesSchema = {
  ...playlistSchema,
  required: ["ranges", "times", "order"],
  properties: {
    ranges: {
      type: "array",
      description: "要读的篇，一段或几段，按用户说的先后排；可以不连续，也可以来自不同的书",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["bookRef", "fromChapterRef", "toChapterRef"],
        properties: {
          bookRef: playlistSchema.properties.bookRef,
          fromChapterRef: playlistSchema.properties.fromChapterRef,
          toChapterRef: playlistSchema.properties.toChapterRef,
        },
      },
    },
    times: playlistSchema.properties.times,
    order: playlistSchema.properties.order,
  },
};

/** 认得「几段」的 App 同时认得「一次几个列表」：每个列表自带书、段、遍数、顺序。 */
const playlistBatchSchema = {
  type: ["object", "null"],
  additionalProperties: false,
  required: ["lists"],
  properties: {
    lists: {
      type: "array",
      description: "要建的列表，用户要几个就给几个；只要一个时数组里就一项",
      items: { ...playlistRangesSchema, type: "object" },
    },
  },
};

/** 本次请求用的工具定义。 */
export function toolFor(ctx: ChatContext): typeof TOOL {
  if (!ctx.playlist) return TOOL;
  const p = PARAMETERS_SCHEMA;
  return {
    type: "function",
    function: {
      ...TOOL.function,
      description: "把用户这句话变成一个记遍数提案（记账/反问/摆清单）或一个播放列表提案，或判定两者都不是（none）。提案要用户在确认卡上点确认才生效。",
      parameters: {
        ...p,
        required: [...p.required, "playlist"],
        properties: {
          ...p.properties,
          action: {
            ...p.properties.action,
            enum: [...ACTIONS, PLAYLIST_ACTION],
            description: p.properties.action.description +
              "；make_playlist=安排接下来要读哪几篇、读几遍（还没读），给 playlist，出确认卡",
          },
          playlist: { ...(ctx.playlistRanges ? playlistBatchSchema : playlistSchema), description: "只在 make_playlist 时给；其余 action 填 null" },
        },
      },
    },
  } as typeof TOOL;
}

/** 原话里跟「遍／次／轮」连着说的数字：列表遍数只认这些（「第一到第五篇」里的一和五不算）。 */
export function extractTimes(text: string): Set<number> {
  const out = new Set<number>();
  for (const m of text.matchAll(/(\d+|[零〇一二两兩三四五六七八九十拾百佰]+)\s*[遍次轮輪]/g)) {
    const v = /^\d+$/.test(m[1]) ? parseInt(m[1], 10) : parseChineseNumber(m[1]);
    if (v !== null) out.add(v);
  }
  return out;
}

const PLAYLIST_WORDS = /列表|清单|清單|歌单|播放器|播放列|整轮|整輪|循环|循環/;
/** 明说已经读过、或在改账 */
const RECORD_WORDS = /[读讀听聽念背]了|[读讀听聽]完|记|記|刚|剛|昨|前天|加|减|減|改/;

/**
 * 原话是在安排接下来要读的，而不是记已经读过的：明说列表／播放器／循环，或「读／听……从哪到哪」，
 * 且没有任何已经发生、或改账的说法。这种话不许当记账。
 */
export function isPlanUtterance(text: string): boolean {
  if (/了|记|記|刚|剛|昨|前天|加|减|減|改/.test(text)) return false;
  return PLAYLIST_WORDS.test(text) || /[读讀听聽].*[到至]|[到至].*[读讀听聽]/.test(text);
}

export interface Turn {
  role: string;
  content: string;
}

/** App 在卡片落定后写进上下文的话：到这里，上一件事就办完了 */
const DONE_MARKS = /^(已建播放列表|已解析出 \d+ 条记账)/;

/** 当前这件事里用户说过的话，新的在前（最后一句是本轮原话）。 */
export function threadUserTexts(history: Turn[]): string[] {
  const out: string[] = [];
  for (let i = history.length - 1; i >= 0; i--) {
    const m = history[i];
    if (m.role === "assistant" && DONE_MARKS.test(m.content)) break;
    if (m.role === "user") out.push(m.content);
  }
  return out;
}

/**
 * 建列表常要来回几句（「确定了」「合在一起」），遍数不一定在最后一句里：
 * 认最近一句说过遍数的话。
 */
export function playlistTimes(texts: string[]): Set<number> {
  for (const t of texts) {
    const s = extractTimes(t);
    if (s.size) return s;
  }
  return new Set();
}

/** 本轮是在安排（而不是记账）：原话本身如此，或还在谈播放列表且这句没说读过什么。 */
export function isPlanTurn(texts: string[]): boolean {
  const last = texts[0] ?? "";
  if (isPlanUtterance(last)) return true;
  return !RECORD_WORDS.test(last) && texts.slice(1).some((t) => PLAYLIST_WORDS.test(t));
}

type OneList = { errors: string[]; fallback?: ValidateResult["fallback"]; list?: Obj };

function checkList(raw: unknown, ctx: ChatContext, saidTimes: Set<number> | null): OneList {
  if (!isObj(raw)) return { errors: ["make_playlist 必须给 playlist 对象"] };
  const rawRanges = ctx.playlistRanges ? raw.ranges : [raw];
  if (!Array.isArray(rawRanges) || rawRanges.length === 0 || rawRanges.length > OPS_MAX) {
    return { errors: [`playlist.ranges 必须是 1..${OPS_MAX} 段`] };
  }
  const ranges: Obj[] = [];
  for (const g of rawRanges) {
    const book = isObj(g) ? ctx.books.find((b) => b.bookRef === g.bookRef) : undefined;
    if (!isObj(g) || !isInt(g.bookRef) || !book) return { errors: ["playlist 的 bookRef 必须是目录里的书序号"] };
    const has = (ref: unknown) => isInt(ref) && book.chapters.some((c) => c.chapterRef === ref);
    if (!has(g.fromChapterRef) || !has(g.toChapterRef)) {
      return { errors: [`playlist 的起止篇序号都必须属于书${book.bookRef}《${book.title}》`] };
    }
    const from = g.fromChapterRef as number;
    const to = g.toChapterRef as number;
    if (to < from) return { errors: ["playlist.toChapterRef 不能在 fromChapterRef 之前"] };
    ranges.push({ bookRef: book.bookRef, fromChapterRef: from, toChapterRef: to });
  }
  const times = raw.times;
  if (!isInt(times) || times < 1 || times > PLAYLIST_TIMES_MAX) {
    return { errors: [`playlist.times 必须是 1..${PLAYLIST_TIMES_MAX} 的整数`] };
  }
  if (!PLAYLIST_ORDERS.includes(raw.order as string)) {
    return { errors: ["playlist.order 只能是 per_chapter/rounds"] };
  }
  if (saidTimes && !saidTimes.has(times)) {
    return {
      errors: [`playlist.times=${times} 没有出处：用户没说每篇读 ${times} 遍，没说遍数应改走 clarify`],
      fallback: { action: "clarify", reply: "还差一项：每篇读几遍？回一个数就行，比如「20遍」" },
    };
  }
  const tail = { times, order: raw.order };
  return { errors: [], list: ctx.playlistRanges ? { ranges, ...tail } : { ...ranges[0], ...tail } };
}

function validatePlaylist(raw: unknown, ctx: ChatContext, reply: string, texts: string[]): ValidateResult {
  if (!isObj(raw)) return { ok: false, errors: ["make_playlist 必须给 playlist 对象"] };
  const items = ctx.playlistRanges ? raw.lists : [raw];
  if (!Array.isArray(items) || items.length === 0 || items.length > OPS_MAX) {
    return { ok: false, errors: [`playlist.lists 必须是 1..${OPS_MAX} 个列表`] };
  }
  // 一个列表：认最近一次说的遍数（改口为准）；几个列表各有遍数，可能分几句说的
  const saidTimes = !texts.length
    ? null
    : items.length === 1
    ? playlistTimes(texts)
    : new Set(texts.flatMap((t) => [...extractTimes(t)]));
  const lists: Obj[] = [];
  for (const item of items) {
    const one = checkList(item, ctx, saidTimes);
    if (one.errors.length) return { ok: false, errors: one.errors, fallback: one.fallback };
    lists.push(one.list!);
  }
  return {
    ok: true,
    errors: [],
    action: PLAYLIST_ACTION,
    reply,
    proposal: ctx.playlistRanges ? { lists } : lists[0],
  };
}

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
  /** 请求方认得播放列表动作 */
  playlist?: boolean;
  /** 请求方认得一个列表里放几段不连续的篇 */
  playlistRanges?: boolean;
}

/** 短规矩（只讲判断，字段含义已在 schema description 里）＋带序号的目录清单。 */
export function buildSystemPrompt(ctx: ChatContext): string {
  const lines: string[] = [];
  lines.push("你是弦歌（时习）的记遍数助手。你只做一件事：把用户最后一句话变成一次 propose_pass_action 调用。");
  lines.push(`今天是 ${ctx.today}。日期只认今天、昨天、前天；说「昨天」「前天」时按今天换算成 YYYY-MM-DD 写进 op 的 date，没说日期就是今天。`);
  lines.push("判断规则：");
  lines.push("1. 能确定地翻成记账操作（哪本书、哪篇或整本、多少遍、哪天都定得下来）→ record，ops 给全；一句多事拆成多条 ops。");
  lines.push("2. 缺关键信息、且用一句话问清最快（没说遍数、日期含糊或超出三天、整本说要改成 N 遍）→ clarify，reply 里具体问到缺哪一项。");
  lines.push("3. 缺的是哪本书或哪一篇，分两种：原话完全没提书、也没提篇（如只说「读了三遍」），或提了第几篇/节却没说哪本书 → clarify 问是哪本书哪一篇；原话用了指代（「那本书」「这本书」）却没说清是哪本、篇名对不上目录、或用户明说要看清单 → show_list：缺书给 listKind=book；已知是哪本书、缺篇给 listKind=chapter 并填那本书的 bookRef。");
  lines.push("4. 与记账无关（闲聊、问天气、让写文章）→ none，reply 里一句话说明这里是记遍数的地方，并给一个说法示例。");
  lines.push("5. 数字：中文数字（一、两、十一、二十一）转整数；遍数必须出自原话——原话没说遍数绝不许猜、绝不许默认 1，走 clarify 问遍数；模糊量词（几遍、好几遍）同样不许猜，走 clarify。遍数只能是整数，半遍记不了，走 clarify。");
  lines.push("6. 动作：读了/加/再记＝delta 正数；减/多记了/记多了＝delta 负数；改成/其实是/应该是 N 遍＝set（只许单篇，整本说 set 走 clarify）。");
  lines.push("7. 篇名简繁互认（陽貨＝阳货）；「第 N 篇/节」按下面目录的顺序从 1 数起；「最后一篇」是该书末篇；大学/中庸口头说的「节/章」与「篇」同义。");
  lines.push("8. 任一部分拿不准，整单走 clarify 或 show_list，不出半张卡。reply 只写一句话，不复述 ops 字段。");
  lines.push("9. 原话点到的篇名必须对到目录里同名那一篇的序号，不许记到前后相邻篇；原话点名了某一篇，就不许整本记账。");
  if (ctx.playlist) {
    lines.push("10. 另有一个动作 make_playlist（建播放列表）：用户在安排接下来要读／听哪几篇（如「读《论语》第一到第五篇，每篇三遍」「给我排一个学而、为政各两遍的列表」）→ make_playlist，给 playlist：" + (ctx.playlistRanges ? "一段或几段篇目（不连续、跨书都可以放进同一个列表的 ranges，按说的先后排）" : "同一本书里连续的起止篇") + "、每篇几遍、顺序。说的是已经读过的（读了、读完了、加、记上）仍是 record。像「读《论语》第一篇到第三篇，每篇两遍」这样没有「了／记／加」的话是安排，不是记账。分不清是安排还是记账" + (ctx.playlistRanges ? "" : "、跨两本书、篇目不连续") + "、或没说几遍 → clarify。顺序：说「整轮」「全部读完一遍再从头」给 rounds，否则 per_chapter。");
    lines.push("11. 建列表的对话：书、篇、每篇几遍在前面几轮里说齐了，就直接给 make_playlist，不要再用文字问「对吗」——确认卡本身就是让用户确认的。用户后来改口的，以最后说的为准。" + (ctx.playlistRanges ? "用户要几个列表就在 lists 里一次给全（各自的篇目、遍数、顺序可以不同；一个列表里各篇遍数不同时分成几个列表）" : "一次只能建一个列表，要两个时先给第一个，reply 里说明确认后再说第二个") + "。做不到的事要直说做不到、为什么、建议怎么办；不要把上一轮问过的话原样再问一遍。");
  }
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
  /** 确定性语义校验（篇名锁定/遍数出处）判失败时的兜底出口：重试仍犯时
   * 由 index.ts 把整单改成这个 clarify 返回（fail-closed，绝不落错账）。 */
  fallback?: { action: "clarify"; reply: string };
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
  if (mode === "delta" && (value === 0 || value < -999 || value > 999)) {
    errs.push(`${path}.value 在 delta 时必须是非零整数 -999..999`);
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

// ---------------- 确定性语义校验（线上联测修复批） ----------------
//
// 联测暴露两类主线/兜底线共有的语义错误，根源不在结构而在模型对目录与
// 原话的对齐不可靠：(A) 原话明明点名陽貨，ops 却落到相邻篇（微子、子
// 路）；(B) 原话没说遍数，模型自行猜 count=1。这两类不靠 prompt 碰运
// 气，靠下面两个确定性校验器兜底（主防线），prompt 口径只是第二道：
// A 篇名锁定：原话里恰好点到目录中某一篇，就锁定那一篇；ops 与之不符
//   判失败回喂，重试仍犯 → fallback 改出 clarify。
// B 遍数出处：record 的每个 value 必须能在原话里找到对应的数字说法
//   （阿拉伯数字或中文数字，含「一百」这类合成数）；原话没有任何遍数
//   表达而 op 带了 count 同样判失败；重试仍犯 → fallback 改出 clarify。
// 两个校验器只在调用方传入 userText（用户最后一句原话）时启用。

const TRAD_TO_SIMP: Record<string, string> = {
  學: "学", 為: "为", 長: "长", 鄉: "乡", 黨: "党", 顏: "颜", 淵: "渊",
  憲: "宪", 衛: "卫", 靈: "灵", 陽: "阳", 貨: "货", 張: "张", 堯: "尧",
  節: "节", 論: "论", 語: "语", 進: "进", 貢: "贡", 問: "问", 傳: "传",
  書: "书", 門: "门", 則: "则", 樂: "乐", 禮: "礼", 義: "义",
};
function simpVariant(s: string): string {
  return [...s].map((ch) => TRAD_TO_SIMP[ch] ?? ch).join("");
}

/** 篇名尾巴的序数（「陽貨第十七」「學而第一」），剥掉后是可直接点名的核心名。 */
const ORDINAL_TAIL = /第[〇零一二三四五六七八九十百千\d]+[篇節节章回]?$/;

export interface ChapterLock {
  bookRef: number;
  bookTitle: string;
  chapterRef: number;
  chapterTitle: string;
}

/** 篇名锁定：原话恰好点到目录中某一篇（全名或核心名，简繁互认）时返回
 * 那一篇；没点到、或同时点到多篇（无从锁定）时返回 null。 */
export function matchChapterLock(text: string, ctx: ChatContext): ChapterLock | null {
  if (!text) return null;
  const hits = new Map<number, ChapterLock>();
  for (const b of ctx.books) {
    for (const c of b.chapters) {
      const core = c.title.replace(ORDINAL_TAIL, "");
      const keys = new Set<string>([c.title, simpVariant(c.title)]);
      if (core && core !== c.title) {
        keys.add(core);
        keys.add(simpVariant(core));
      }
      for (const k of keys) {
        if (k.length >= 2 && text.includes(k)) {
          hits.set(c.chapterRef, {
            bookRef: b.bookRef,
            bookTitle: b.title,
            chapterRef: c.chapterRef,
            chapterTitle: c.title,
          });
          break;
        }
      }
    }
  }
  if (hits.size !== 1) return null;
  return [...hits.values()][0];
}

const CN_DIGIT: Record<string, number> = {
  零: 0, 〇: 0, 一: 1, 二: 2, 两: 2, 兩: 2, 三: 3, 四: 4, 五: 5,
  六: 6, 七: 7, 八: 8, 九: 9,
};
const CN_UNIT: Record<string, number> = {
  十: 10, 拾: 10, 百: 100, 佰: 100, 千: 1000, 仟: 1000,
};

/** 解析一串连续中文数字（如「二十一」「一百」「十」），解不出返回 null。 */
export function parseChineseNumber(run: string): number | null {
  let result = 0;
  let current = -1; // 最近读到的个位数；-1 = 还没有（「十」开头按 1 算）
  let seen = false;
  for (const ch of run) {
    if (ch in CN_DIGIT) {
      current = CN_DIGIT[ch];
      seen = true;
      continue;
    }
    const unit = CN_UNIT[ch];
    if (unit === undefined) return null;
    seen = true;
    result += (current < 0 ? 1 : current) * unit;
    current = -1;
  }
  if (!seen) return null;
  if (current >= 0) result += current;
  return result;
}

/** 原话里出现过的全部数字（阿拉伯数字＋中文数字），供遍数出处校验。 */
export function extractNumbers(text: string): Set<number> {
  const out = new Set<number>();
  if (!text) return out;
  for (const m of text.matchAll(/\d+/g)) out.add(parseInt(m[0], 10));
  for (const m of text.matchAll(/[零〇一二两兩三四五六七八九十拾百佰千仟]+/g)) {
    const v = parseChineseNumber(m[0]);
    if (v !== null) out.add(v);
  }
  return out;
}

/** 校验模型回填的 tool arguments（结构＋业务规则），通过则产出序号形态提案。
 * userText 传入时（线上路径必传）额外跑篇名锁定与遍数出处两道确定性校验。 */
export function validateArgs(
  raw: unknown,
  ctx: ChatContext,
  userText?: string,
  history: Turn[] = [],
): ValidateResult {
  const texts = history.length ? threadUserTexts(history) : userText ? [userText] : [];
  if (!isObj(raw)) return { ok: false, errors: ["参数必须是 JSON 对象"] };
  const a = raw;
  const action = a.action;
  if (ctx.playlist && action === PLAYLIST_ACTION) {
    return validatePlaylist(a.playlist, ctx, typeof a.reply === "string" ? a.reply.trim() : "", texts);
  }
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
  if (ctx.playlist && isPlanTurn(texts)) {
    return {
      ok: false,
      errors: ["原话是在安排接下来要读的（列表／循环／从哪篇读到哪篇），还没读，不许 record，应走 make_playlist；缺起止篇或遍数走 clarify"],
      fallback: { action: "clarify", reply: "你是要建播放列表吗？说一下从哪篇到哪篇、每篇几遍" },
    };
  }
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
  // 结构过关后跑确定性语义校验（篇名锁定＋遍数出处），只认用户原话。
  let fallback: ValidateResult["fallback"];
  if (userText) {
    const lock = matchChapterLock(userText, ctx);
    if (lock) {
      let hit = false;
      let lockFailed = false;
      ops.forEach((o, i) => {
        if (o.bookRef !== lock.bookRef) return;
        if (o.scope === "book") {
          errs.push(`ops[${i}] 原话点名了《${lock.bookTitle}》${lock.chapterTitle}（序号 ${lock.chapterRef}），不许整本记账，应 scope=chapter 且 chapterRef=${lock.chapterRef}`);
          lockFailed = true;
        } else if (o.chapterRef === lock.chapterRef) {
          hit = true;
        } else {
          errs.push(`ops[${i}].chapterRef 应为 ${lock.chapterRef}：原话点名的是《${lock.bookTitle}》${lock.chapterTitle}，不许记到其他篇`);
          lockFailed = true;
        }
      });
      if (!hit && !lockFailed) {
        errs.push(`原话点名了《${lock.bookTitle}》${lock.chapterTitle}（序号 ${lock.chapterRef}），ops 里必须有一条 chapterRef=${lock.chapterRef} 的记录`);
        lockFailed = true;
      }
      if (lockFailed) {
        fallback = {
          action: "clarify",
          reply: `你说的是《${lock.bookTitle}》${lock.chapterTitle}吗？我这边没对准，请确认一下是哪一篇、读了几遍`,
        };
      }
    }
    const nums = extractNumbers(userText);
    let countFailed = false;
    ops.forEach((o, i) => {
      const value = o.value as number;
      const need = o.mode === "set" ? value : Math.abs(value);
      if (nums.has(need)) return;
      countFailed = true;
      errs.push(nums.size === 0
        ? `ops[${i}].value=${value} 没有出处：原话里没有任何遍数说法，没说遍数绝不许猜，应改走 clarify 问遍数`
        : `ops[${i}].value=${value} 在原话里找不到对应的数字说法（原话出现的数字：${[...nums].sort((x, y) => x - y).join("、")}），遍数必须出自原话`);
    });
    if (countFailed && !fallback) {
      fallback = { action: "clarify", reply: "遍数我没听清，请问一共是几遍？" };
    }
  }
  if (errs.length) return { ok: false, errors: errs, ...(fallback ? { fallback } : {}) };
  return { ok: true, errors: [], action: "record", reply, proposal: { ops } };
}

// ---------------- 建议消息通道（v1.43.0，与记账通道分开的请求类型） ----------------
//
// 路由口径（用户 2026-12-05 裁断）：在线时建议由线上 AI 判断——输入是近
// 14 天记账 ops 摘要（阅读记录），隐私开关打开时才附带近几天已落账的
// 用户原话（学他的说法风格）；离线走 App 本地规律引擎，不经本通道。
// 本通道只产出「他今天大概会说的话」的候选句：点发后仍走记账通道的
// 解析＋确认卡，建议本身永不直接落账。校验口径与记账通道一致：结构
// 不合规整单判失败，回喂重试 1 次，再败 fail-closed。

export const SUGGEST_TOOL_NAME = "propose_suggestions";
export const SUGGESTIONS_MAX = 3;
export const UTTERANCE_MAX = 80;
export const REASON_MAX = 120;

export const SUGGEST_PARAMETERS_SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["suggestions"],
  properties: {
    suggestions: {
      type: "array",
      maxItems: SUGGESTIONS_MAX,
      description: "今天的建议句，至多 3 条，按把握从大到小排；没有把握就给空数组，不许硬凑",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["utterance", "reason"],
        properties: {
          utterance: {
            type: "string",
            description: "一句完整、可直接发送的记遍数的话（哪本书、哪篇或整本、多少遍都定得下来；不写日期默认今天）",
          },
          reason: {
            type: "string",
            description: "为什么觉得他今天会这么说（一句话，内部依据，不展示原文细节）",
          },
        },
      },
    },
  },
};

export const SUGGEST_TOOL = {
  type: "function",
  function: {
    name: SUGGEST_TOOL_NAME,
    description: "根据用户近几天的诵读记账规律，给出至多 3 条「他今天大概会说的记遍数的话」。建议只是候选句：用户点发后还要经记账解析与确认卡，永不直接落账。",
    strict: true,
    parameters: SUGGEST_PARAMETERS_SCHEMA,
  },
};

/** App 组装的阅读摘要（近 14 天记账 ops，序号不出现、全是标题文本）。 */
export interface SuggestReadingItem {
  book: string;
  scope: "chapter" | "book";
  chapter: string | null;
  mode: "delta" | "set";
  value: number;
}

export interface SuggestReadingDay {
  date: string;
  items: SuggestReadingItem[];
}

/** 建议通道系统提示词：只讲判断与纪律，数据段由摘要拼装。 */
export function buildSuggestPrompt(
  today: string,
  reading: SuggestReadingDay[],
  userTexts: string[] | null,
): string {
  const lines: string[] = [];
  lines.push("你是弦歌（时习）的建议助手。下面是用户近几天的诵读记账记录，请预测他今天会说哪句记遍数的话，用 propose_suggestions 给出至多 3 条候选。");
  lines.push(`今天是 ${today}。`);
  lines.push("判断规则：");
  lines.push("1. 只从记录里看得出的规律出发：同一本书逐日往下读下一篇、两组隔日交替、同一内容固定重复、隔固定天数再来一次——有哪种规律就按哪种往下推今天这一句。");
  lines.push("2. 每条 utterance 必须是一句能直接发送的记账话：哪本书、哪篇或整本、多少遍都定得下来；书与篇只能用记录里出现过的，不许编造目录里没有的篇。");
  lines.push("3. 今天已经记过的那句不要再建议；规律断了、样本太少、拿不准 → 宁可少给或给空数组，不许硬凑。");
  lines.push("4. reason 用一句话说清依据（如「连着三天逐篇往下读」），不复述隐私细节。");
  if (userTexts && userTexts.length > 0) {
    lines.push("5. 候选句的说法风格尽量学他平时的原话（语气词、书名号、数字写法），但内容只能来自下面的记账规律，不许从原话里猜新内容。");
  }
  lines.push("记账记录（日期→当天记了什么）：");
  if (reading.length === 0) {
    lines.push("（无记录）");
  } else {
    for (const d of reading) {
      const parts = d.items.map((it) => {
        const what = it.scope === "book" ? `《${it.book}》整本` : `《${it.book}》${it.chapter ?? ""}`;
        return it.mode === "set" ? `${what} 改成 ${it.value} 遍` : `${what} ${it.value} 遍`;
      });
      lines.push(`${d.date}：${parts.join("；")}`);
    }
  }
  if (userTexts && userTexts.length > 0) {
    lines.push("他近几天的原话（只供学说法风格）：");
    for (const t of userTexts) lines.push(`- ${t}`);
  }
  return lines.join("\n");
}

export interface SuggestValidateResult {
  ok: boolean;
  errors: string[];
  suggestions?: { utterance: string; reason: string }[];
}

/** 校验建议输出：结构不合规整单失败（App 收到 ok:false 就回落本地引擎）。 */
export function validateSuggestions(raw: unknown): SuggestValidateResult {
  if (!isObj(raw)) return { ok: false, errors: ["参数必须是 JSON 对象"] };
  const arr = raw.suggestions;
  if (!Array.isArray(arr)) return { ok: false, errors: ["suggestions 必须是数组"] };
  if (arr.length > SUGGESTIONS_MAX) {
    return { ok: false, errors: [`suggestions 至多 ${SUGGESTIONS_MAX} 条`] };
  }
  const errs: string[] = [];
  const out: { utterance: string; reason: string }[] = [];
  const seen = new Set<string>();
  arr.forEach((it, i) => {
    if (!isObj(it)) { errs.push(`suggestions[${i}] 必须是对象`); return; }
    const u = typeof it.utterance === "string" ? it.utterance.trim() : "";
    if (!u) { errs.push(`suggestions[${i}].utterance 必须是非空字符串`); return; }
    if (u.length > UTTERANCE_MAX) {
      errs.push(`suggestions[${i}].utterance 至多 ${UTTERANCE_MAX} 字`);
      return;
    }
    if (typeof it.reason !== "string") {
      errs.push(`suggestions[${i}].reason 必须是字符串`);
      return;
    }
    const reason = (it.reason as string).trim();
    if (reason.length > REASON_MAX) {
      errs.push(`suggestions[${i}].reason 至多 ${REASON_MAX} 字`);
      return;
    }
    if (seen.has(u)) return; // 同句重复只留一条，不算坏输出
    seen.add(u);
    out.push({ utterance: u, reason });
  });
  if (errs.length) return { ok: false, errors: errs };
  return { ok: true, errors: [], suggestions: out };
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

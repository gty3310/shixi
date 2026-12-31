# 弦歌（时习）设计稿：AI 聊天 v2 —— tool calling 驱动的交互 UI

- 状态：设计稿（2026-12-05），待 Claude 评审；本文只做设计，不含功能代码，不绑版本号（排期在 v1 气泡线收口后另定）
- 口径来源：用户 2026-12-05 亲定两条——①「这个 chat 的设计要跟知行 App 里 chat 的设计是一个意思：要能够在 chat 里用 tool 来生成 interactive UI」；②「模型层也与知行共用同一个线上模型」（专节见 §4）
- 前身：v1 设计与实现见同目录 `DESIGN.md`（固定系统提示词＋严格 JSON 三态＋App 本地拼确认卡，已上线）。本文是 v1 的输出通道升级设计，不推翻 v1 的记账与安全口径

---

## 1、设计原则：与知行 chat 同构

知行 v2.21.1 已上线的 task-agent 是本设计的蓝本（实现：task-timer 仓 `supabase/functions/task-agent/`，调研依据：同仓 `docs/STRUCTURED-OUTPUT-RESEARCH.zh.md`）。原则逐条对齐：

1. **tool calling 是唯一的 UI 生成通道**。模型不输出待解析的正文标记（v1 的正文 JSON 三态、知行旧版的 `knowdo-proposal` 代码块都属此类），而是调用一个 strict tool；App 把 tool 调用渲染成原生交互组件。调研结论背书：`response_format` 约束的是整条回复，与「正文＋一卡」形态冲突；tool calling 才是为此设计的通道，主流产品（Claude、ChatGPT、Vercel Generative UI 实践）都是正文与 tool part 分开传输、分别渲染。
2. **模型只「提议」，用户点确认才执行**。tool 调用产出的是提案（记遍数确认卡、篇目清单卡），不是既成事实；落账永远发生在用户点「确认记账」之后，且只走 `PassCounter` 唯一入口（红线不变）。
3. **一次至多一个提案**（沿用知行提案纪律）：一轮对话最多出一个 tool 调用、一张卡；卡未决（未确认/未取消）时不叠新卡。
4. **fail-closed**：tool 参数经校验（结构＋业务）不过 → 把错误回喂模型重试至多 1 次；仍不过 → 只回一句文字说明，不出卡、不落账、留痕。绝不出现「校验不过却拼出一张半对的卡」。
5. **用协议消灭编造**：下发给模型的篇目目录带**临时序号**（见 §2.3），模型只能回填序号，App 再映射回 bookId／chapterIndex。编造书名、篇名、越界序号在协议层不可能发生——与知行 task-agent 的临时序号 ref 同一手法（知行侧另有一条已对齐的纪律可借鉴：重动作必须显式给序号，不吃上下文兜底；弦歌的落账确认卡本身即是兜底，故序号一律显式）。
6. **校验两边共用一套口径**：函数侧校验一遍、App 侧渲染前再验一遍，字段规则只认同一份合同（§3）。知行的教训写明在案：合同两半改一边漏一边，会出现「函数说合规、App 说不合规」的静默退回——改合同必须两边同改。
7. **正文与结构化部分分离**：模型的一句话说明（reply）与 tool 参数分开传输、分别渲染——reply 进对话流作普通气泡，tool 参数只用于渲染卡片，卡面字段一律由 App 用本地数据拼装，不用模型原话（防幻觉污染展示，v1 口径延续）。

与知行的结构差异（同构≠照抄，差异在 §3.3 列表）：弦歌没有自由聊天线，函数只做记遍数一件事，不需要知行那套「聊天 Agent／任务 Agent 路由分工」；弦歌没有账号体系，函数无用户 JWT（安全补偿沿用 v1：限速＋窄任务口＋OpenRouter 月度上限）。

---

## 2、工具集草案

### 2.1 主案：单 tool 多 action（与知行 `propose_task_action` 同构）

tool 名：`propose_pass_action`（strict）。参数 schema 草案（全字段 required＋`additionalProperties:false`，可选字段填 null，每字段带 description 写明含义——字段含义进 schema、判断规矩进短 system prompt，与知行同一分工）：

```json
{
  "type": "object",
  "additionalProperties": false,
  "required": ["action", "reply", "ops", "listKind", "bookRef"],
  "properties": {
    "action": {
      "type": "string",
      "enum": ["record", "clarify", "show_list", "none"],
      "description": "record=这句话能确定地翻成记账操作，出确认卡；clarify=缺书/缺篇/缺数等关键信息，reply 里文字反问；show_list=需要用户从清单里点选（缺哪本书或哪一篇、或用户明说要看清单），出清单卡；none=这句话不是记账（如闲聊、问天气）"
    },
    "reply": {
      "type": "string",
      "description": "给用户看的一句话：交代你要做什么；clarify 时写具体的反问（问清缺的是书、篇、数哪一项）；不复述 ops 字段"
    },
    "ops": {
      "type": ["array", "null"],
      "description": "只在 record 时给，一句多事可多条；其余 action 填 null",
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["bookRef", "scope", "chapterRef", "date", "mode", "value"],
        "properties": {
          "bookRef": { "type": "integer", "description": "书的临时序号，只能从请求下发的目录里选" },
          "scope": { "type": "string", "enum": ["chapter", "book"], "description": "chapter=单篇；book=整本（该书每一篇同增减）" },
          "chapterRef": { "type": ["integer", "null"], "description": "篇的临时序号，只能从目录里选；scope=book 时填 null" },
          "date": { "type": "string", "description": "记账日期 YYYY-MM-DD，只能是 today、昨天或前天" },
          "mode": { "type": "string", "enum": ["delta", "set"], "description": "delta=相对增减；set=改成 N 遍（仅单篇，整本禁用）" },
          "value": { "type": "integer", "description": "delta 为非零整数 -99..999；set 为 0..999" }
        }
      }
    },
    "listKind": {
      "type": ["string", "null"],
      "enum": ["book", "chapter", null],
      "description": "只在 show_list 时给：book=摆书目清单让用户选书；chapter=摆某本书的篇目清单让用户选篇；其余 action 填 null"
    },
    "bookRef": {
      "type": ["integer", "null"],
      "description": "只在 show_list 且 listKind=chapter 时给：摆哪本书的篇目，只能从目录里选；其余情况填 null"
    }
  }
}
```

备选案：拆成三个 tool（`propose_pass_ops`／`ask_clarify`／`show_chapter_list`）。主案取单 tool 的理由与知行相同：tool 数量少时单 tool 多 action 的合同最好维护、一份 schema 一处校验；是否拆开列入待评审问题 1，不在本稿拍死。

### 2.2 每个 action 渲染成什么 UI、用户能做什么

| action | 渲染 | 用户交互 | 交互之后 |
|---|---|---|---|
| `record` | **记遍数确认卡**（沿用 v1 确认卡形态与字段口径：书名、篇名/整本、日期、动作、落账预览，全部由 App 用本地账本与目录拼装） | ①点「确认记账」；②点某一条 op 行**改数**（弹出遍数编辑，复用既有改数弹框口径，改完回卡、预览按新值重算）；③点「取消」 | 确认 → 逐条经 `PassCounter` 落账（set 在 App 侧换算 delta，映射表同 v1 §4），卡底按钮行换成回执行（再读账本回显，不拿预览值冒充）；取消 → 整卡作废（多条同进同退） |
| `clarify` | **纯文字反问气泡**（无卡） | 打字补充后发送（带既有 10 轮本机上下文） | 补充内容作为新一轮请求重走解析；反问必须具体到缺哪一项（知行 ask_clarify 同口径） |
| `show_list` | **清单卡**：书目清单（每行：书名＋篇数）或篇目清单（每行：篇名＋该篇今日已记遍数，均由 App 用本地目录与账本拼装，模型只决定摆哪一本、摆书还是摆篇） | ①点选一行；②点「取消」关卡 | 点选 = 一次结构化选择事件（见 §2.4 的待定状态处理，评审问题 3）：App 把点选结果与待定上下文合成为一条明确指令，直接组出 `record` 确认卡，不再绕模型重解析；取消 → 关卡、回一句文字说明 |
| `none` | **纯文字回复**（reply 原样作气泡） | 继续打字 | 不出卡、不落账；与 v1 的 unparsable 语义对应，但措辞由 reply 给出（仍受短规矩约束：只说明这儿是记遍数的地方并给一句说法示例） |

卡片通用纪律（与知行 ChatPanel 提案卡、弦歌 v1 确认卡同一套交互语言）：卡活在对话流里、卡头一句话点明是什么卡、主按钮最多两个、用户决定后按钮行替换为一行状态回执；东方极简配色不变（米白／墨青黑／朱砂只点确认钮）。

### 2.3 临时序号方案

1. 请求下发的 catalog 每本书带 `bookRef`（1..N）、每篇带 `chapterRef`（全目录统一递增或书内递增＋bookRef 定位，二选一在实现时定，合同里写死一种）；序号只在本次请求内有效，不落盘、不跨轮复用。
2. 模型回填的任何 ref 必须命中本次下发集合，否则校验不过（函数侧＋App 侧双验）。
3. App 收到后把 ref 映射回真实 bookId／chapterIndex 再渲染与落账；真实 id 永不出现在给模型的文本里（v1 是直填 bookId／chapterIndex，v2 改为序号制——这是 v1→v2 的实质变化之一，见 §5）。

### 2.4 点选清单后的待定状态（草案，评审问题 3）

`show_list` 出现时，用户那句话里往往已有部分信息（如「读了三遍」缺篇、「陽貨」缺遍数）。草案：App 侧持有一份**待定上下文**（pending：已知的 ops 骨架＋缺失项），随清单卡一同存在；用户点选后 App 本地合成完整 ops、直接出确认卡。pending 只存本机内存／对话层状态，关掉对话层即弃；点选合成的 ops 仍须过 App 侧同一套校验才出卡。另一种做法（点选当作一条新用户指令、重走云端解析）更简单但多一跳网络且可能再被反问，草案不取——请评审裁断。

---

## 3、与知行的合同共享

### 3.1 一份 JSON Schema 真源

1. 弦歌侧合同落点：`supabase/functions/shixi-chat/contract.ts`——一份 JSON Schema（§2.1）＋手写校验（结构＋业务规则），与知行 task-agent 的 `contract.ts` 同一落地形态（知行调研曾建议 Zod 作真源，现行实现是「JSON Schema＋手写校验」先行落地、功能等价、无额外依赖；弦歌跟随现行形态，不抢先换 Zod）。
2. App 侧的另一半：`AiPassPlanner` 按同一字段口径校验＋做 ref 映射；合同文件头注明「改字段规则必须两边同改」（照知行 contract.ts 的既有注记办理）。
3. 共用的是**模式与纪律**，不是同一份文件：两个 App 领域不同（任务 vs 遍数），schema 各一份；共用的清单是——单 tool 多 action、全字段 required＋additionalProperties:false、nullable 表达可选、字段含义写进 description、临时序号、校验回喂重试、fail-closed。是否进一步抽公共合同库，列入评审问题 4。

### 3.2 云端执行口径（函数侧）

1. 请求带 `tools`＋strict，上游调用强制 `provider.data_collection="deny"`（沿用 v1／知行守卫同口径）、`parallel_tool_calls:false`；防参数被静默忽略按调研结论处理（`provider.require_parameters` 一类约束，落地时按当时 OpenRouter 实情核对）。
2. 弦歌函数只做记遍数一件事、请求到达即记账语境，故不设知行那种「先路由再决定走哪条线」：tool 恒挂，模型用 `action=none` 兜底非记账内容；是否需要 `tool_choice:required` 强制每轮必出 tool 调用——草案取「必出」（none 也是一个 action，恒出调用可让响应形态单一、解析路径唯一），请评审确认（并入问题 2 一并看）。
3. 校验失败：把 errors 逐条回喂模型重试至多 1 次（知行 task-agent 现行做法）；仍失败 fail-closed——回 200＋`{ok:false}` 形态的失败结构，App 只显示一句大白话文字，不出卡。
4. system prompt 改为**短规矩**（只讲判断：四种 action 的分工、缺什么走 clarify 还是 show_list、整本禁 set、模糊量词不许猜），字段含义全部下沉到 schema description；目录（带序号）随请求拼入，与知行「清单拼进 prompt」同法。

### 3.3 本地小模型路线（合同同源）

1. 同一份 JSON Schema 转 GBNF 约束本地模型输出——与知行同一套路：知行现行 GBNF 是手写的、其落地顺序第 5 步正是「改由同一份 JSON Schema 生成」，弦歌直接按「schema 生成」的新口径走，不先手写一份再改。
2. 本地调用改**两段式**（知行调研结论）：自由回复与结构化提取分开——提取轮单独调用、整段只出符合合同的 JSON（含 action=none）；且 prompt 里要复述字段含义（grammar 本身不进 prompt，模型看不见 schema，只给 grammar 不给说明会掉准确率）。
3. 本地提取出的 JSON 与云端 tool 参数走 **App 侧同一套校验＋同一渲染路径**——合同一份、校验一份、UI 一份，云端/本地只是两个产出方。
4. 差异如实写明：知行已有 llama.cpp 运行时集成，弦歌**尚无**（引入运行时、模型文件分发是独立工程量）；v2 先落云端，本地路线在合同层预留兼容，排期见评审问题 6。

### 3.4 与知行的差异一览

| 维度 | 知行 task-agent | 弦歌 v2（本稿） |
|---|---|---|
| 场景 | 通用聊天里嵌任务操作，有聊天/任务双线＋路由 | 只有记遍数一条线，无路由层 |
| 身份 | 用户 JWT（有账号体系） | 无账号、无 JWT，只带 anon key；补偿＝限速＋窄任务口＋月度上限（v1 §6 口径不变） |
| 下发清单 | 任务清单（临时序号 ref） | 篇目目录（临时序号 bookRef/chapterRef） |
| 重动作纪律 | delete 必须显式 ref | 落账以确认卡为闸，序号一律显式、无兜底回填 |
| 本地模型 | 已集成（llama.cpp＋手写 GBNF） | 未集成，合同层预留（§3.3） |
| 模型链 | gpt-oss-120b 优先＋qwen3-32b 兜底（§4） | 跟随同一模型链（§4） |

---

## 4、模型层共用（用户 2026-12-05 追加定案）

### 4.1 共用口径

1. **同账号、同代理模式**：弦歌与知行共用同一个 OpenRouter 账号、同一把 key（key 只存 Supabase 项目级 Secrets，两边函数各读各的同名 secret）、同一种云端代理模式（App → Supabase Edge Function → OpenRouter，key 不进 App 与仓库）、同一隐私约束（`data_collection=deny`）。此四点 v1 已如此，v2 延续。
2. **同一线上模型链（以知行现行线上为准）**：已核实知行 task-agent 现行线上配置（`supabase/functions/task-agent/index.ts`）：模型链为 **`openai/gpt-oss-120b` 优先、`qwen/qwen3-32b` 兜底**——按链逐个尝试，前者失败（上游失败或无 tool 调用）才落到后者；选此顺序的理由是 gpt-oss-120b 在 OpenRouter 上 strict／tools 支持最广。
3. 弦歌 v1 现行是单模型 `qwen/qwen3-32b`（`SHIXI_CHAT_MODEL` 默认值）——相当于只用了知行链条的兜底档。**v2 口径：shixi-chat 改走与 task-agent 同一条模型链（同名单、同顺序、同尝试逻辑）**，不再自设单模型；今后选型调整与升级两边同步——知行换链，弦歌跟随换；要试新模型，先在一边灰度验证（golden 集＋真实话术），验过再同步另一边。
4. 共用范围只限**结构化任务线**：知行的自由聊天线（chat-proxy 通道）不在共用范围内——弦歌没有自由聊天线，不存在对齐对象。
5. 保留独立覆盖口：`SHIXI_CHAT_MODEL` 一类环境变量保留（可临时独立指定单模型救急/灰度），但**默认口径是跟随知行链**，动用覆盖口要在变更记录里写明理由与回收时间——共用是默认纪律，不是焊死。

### 4.2 好处与代价

好处：

1. **评测可复用**：知行的 golden 联测方法、话术集结构、出卡率/误出卡率的量法可直接移植到弦歌（弦歌 golden 集已有 v1 底子）；一边踩到的 provider 档位坑（哪家 strict 是真 strict、哪家只是强提示）另一边直接受益。
2. **调参经验复用**：温度、重试次数、`require_parameters`、provider 约束这类参数的调优结论两边共享，不重复试错。
3. **行为一致**：同一个用户在两个 App 里得到的解析脾气一致（什么情况反问、什么情况出卡），认知负担低；一边修好的「静默不出卡」类毛病，另一边同链同合同下大概率同步修好。
4. **额度与运维统一**：一把 key、一个 OpenRouter 后台、一个月度上限，两边用量一起看、一起封顶。

代价（如实写明）：

1. **单点依赖**：链上模型或其主力 provider 抖动/下线，两个 App 的 AI 功能同时受影响（兜底档同链内切换只能救一半）。
2. **升级绑定**：不能单独给弦歌换个更便宜或更专的模型试错；任何一边想动模型链，都得评估对另一边的影响，决策变重。
3. **领域适配上限**：任务解析与记遍数解析的话术分布不同，同一链同一参数未必同为最优——共用换来的是「都不差且一致」，可能放弃「各自最优」。

### 4.3 本地小模型同选型

本地路线与知行同选型口径：**Qwen2.5-1.5B-Instruct（GGUF Q4_K_M）＋ llama.cpp ＋ GBNF 约束**——知行已实测此线（离线意图层 JSON 合法率 100%、槽位准确率约 87%），弦歌不另选型、不另调一套参数；§3.3 的「schema 生成 GBNF、两段式、prompt 复述字段含义」也全部沿用知行的结论。弦歌侧的未知数只在引入工程量（运行时集成与模型分发），不在选型本身。

---

## 5、v1 → v2：变与不变

| | v1（现行） | v2（本稿） |
|---|---|---|
| 输出通道 | `response_format: json_object`，模型回正文 JSON 三态（ok/clarify/unparsable） | strict tool calling（`propose_pass_action`），正文 reply 与 tool 参数分离 |
| 卡片生成方 | 模型出 ops JSON → App 本地拼确认卡 | 模型 tool 调用驱动 → App 按 action 语义渲染（确认卡字段仍本地拼装）；新增模型可请求的清单卡 |
| 目标标识 | ops 直填 bookId／chapterIndex | 临时序号（bookRef/chapterRef）回填，App 映射 |
| 校验重试 | 校验不过同问重试 1 次，仍不过回 unparsable | 校验不过把 errors 回喂重试 1 次，仍不过 fail-closed 只回文字 |
| 交互面 | 确认卡（确认/取消） | 确认卡（确认/**改数**/取消）＋清单卡（点选/取消）＋文字反问 |

**不变**（v1 口径全部继承）：

1. 落账只走 `PassCounter` 唯一入口；set→delta 在 App 侧换算；整本只支持相对增减（映射表同 `DESIGN.md` §4）。
2. 先出卡确认、后落账；多条 ops 同卡同进同退。
3. 无网明示失败、草稿本地保留、不假装已记；对话上下文只存本机最近 10 轮。
4. 隐私与安全：原话不落函数日志（只打计数）、不上云存档；函数不连数据库、不读 service_role；无 JWT 的补偿三道闸（限速 best-effort＋窄任务口＋OpenRouter 月度上限）。
5. 建议消息系统（`DESIGN.md` §2A）不受影响：chip 点发后改为走 v2 通道解析回 ops，「点发后必须解析回等值 ops」的往返一致性要求不变。
6. UI 语言：知行提案卡形态＋东方极简，朱砂只点确认钮。

---

## 6、改动面草案（实现时再细化，本文只划界）

| 侧 | 改动 |
|---|---|
| 函数 `shixi-chat` | 新增 `contract.ts`（schema＋校验，§3.1）；`index.ts` 改 tool calling＋模型链（§4.1.3）＋错误回喂重试；系统提示词换短规矩；响应结构改为「reply＋校验后的 proposal」与知行 task-agent 同形态（成功/失败两形） |
| App | `AiChatClient` 改收 tool 结构响应；`AiPassPlanner` 改合同校验＋ref 映射（保留 set→delta 与预览计算）；`AiChatPanel` 新增清单卡渲染、确认卡卡内改数、pending 待定状态（§2.4）；`AiChatConfig` 不变 |
| 联测 | golden 集（`tools/ai_chat_harness/`）断言对象从三态 JSON 改为 tool action＋args；v1 的 20 条样例话术全量迁移，新增 show_list 与卡内改数相关用例 |
| 本地路线 | 本版不落代码；合同与 GBNF 生成口径先在文档层冻结（§3.3），运行时引入另立项 |

---

## 7、待评审问题（请 Claude 逐条回）

1. **工具粒度**：单 tool 多 action（`propose_pass_action`，与知行同构）vs 多 tool 拆分（`propose_pass_ops`／`ask_clarify`／`show_chapter_list`）——弦歌目录小、动作只有四种，哪种更稳、更好维护？
2. **clarify 的通道与 tool 强制策略**：反问走 tool 的一个 action（知行式）还是允许模型直接回文字？与之相关：shixi-chat 是否应 `tool_choice:required` 强制每轮必出 tool 调用（用 none 兜底），还是 auto 让模型在「纯文字」与「出 tool」之间自选？
3. **清单 UI 的状态管理**：`show_list` 点选后按本稿草案由 App 持 pending 待定上下文、本地合成 ops 直接出确认卡，还是把点选当作一条新指令重走云端解析？pending 存哪、活多久、被新一句话打断时怎么处理？
4. **合同共用程度**：知行与弦歌只共「模式与纪律」（现状＋本稿）够不够，还是值得抽一份公共 contract 库／校验器两边共用？共库的版本协同成本与收益是否划算？
5. **共用模型的差异边界**：两个 App 共用同一线上模型链时，system prompt 与工具合同的差异边界划在哪——哪些必须两边一致（如输出纪律、重试与 fail-closed 策略、provider 约束、模型链顺序），哪些各管各（领域规矩、字段口径、话术示例）？一边的调参结论按什么流程沉淀为两边共享基线、又不互相绑死？
6. **本地路线排期**：弦歌现在就跟进本地 1.5B（需引入 llama.cpp 运行时＋模型分发，工程量独立），还是先云端 v2 落地、本地只在合同层预留兼容，等知行「schema 生成 GBNF」在其侧验证完再移植？

---

## 事实来源（本文动笔前已逐项核实）

- 知行 task-agent 实现（task-timer 仓）：`supabase/functions/task-agent/index.ts`——模型链 `MODELS = ["openai/gpt-oss-120b", "qwen/qwen3-32b"]`（文件头注释：gpt-oss-120b 优先，因其 strict/tools 支持最广，qwen3-32b 兜底）、成功/失败两形响应、校验失败回喂重试；`supabase/functions/task-agent/contract.ts`——单 strict tool `propose_task_action`（action 枚举 create/update/delete/create_batch/ask_clarify/none）、全字段 required＋additionalProperties:false＋nullable 表达可选＋每字段 description、临时序号 ref 与「delete 必须显式 ref」纪律、`validateArgs` 结构＋业务校验、短规矩 system prompt（目标 ≤1000 字、字段含义在 schema 里）、文件头「合同两半必须同改」注记。
- 知行调研（task-timer 仓 `docs/STRUCTURED-OUTPUT-RESEARCH.zh.md`，2026-12-05）：机制保证边界对比（tool calling 才是「正文＋一卡」的正道）、OpenRouter per-endpoint strict 档位实情、路由器＋专职 Agent 的通行性与坑、框架选型结论（Zod/手写薄层，不引大框架）、本地线实测（Qwen2.5-1.5B-Instruct GGUF Q4_K_M＋llama.cpp＋手写 GBNF，JSON 合法率 100%、槽位约 87%；落地第 5 步为 GBNF 改由同一 schema 生成＋两段式＋prompt 复述字段含义）。
- 弦歌 v1（songdu-player 仓）：`docs/ai-chat-bubble/DESIGN.md`（三态契约、确认卡字段、PassCounter 映射表、建议消息 §2A、安全与隐私 §6）；`supabase/functions/shixi-chat/index.ts`（现行实现：`response_format: json_object`、单模型 `qwen/qwen3-32b`、函数侧 validate＋同问重试一次、限速 best-effort、不连库不读 service_role）；`app/src/main/java/com/ti/songdu/` 下 `AiChatClient`／`AiPassPlanner`／`AiChatPanel`（现行客户端三件）。
- 仓规矩（songdu-player 仓 `AGENTS.md`）：红线一（遍数单一事实源、落账只走唯一入口、提交前 `check_single_writer.sh` 绿灯）、红线二（系统性修复、禁止补丁止血）。

# 弦歌 v1.39.0 设计稿：AI 聊天气泡（自然语言记遍数）

- 状态：设计稿（2026-12-03），未开工；排期在 v1.38.0（三书主卡统一）之后
- 口径来源：用户 2026-12-03 逐项拍板——入口右下角气泡、第一版只做记遍数、凭据走云端代理、key 与知行共用同一 OpenRouter 账号
- 本文只做设计，不含功能代码

---

## 1、目标与非目标

### 目标（v1.39.0 只做这一件事）

1. App 右下角悬浮聊天气泡，点开对话层，用户用自然语言说读了什么、读了几遍，AI 解析成结构化记账操作。
2. 解析结果**先出确认卡**给用户核对，用户点确认才落账；落账只走现有唯一记账入口 `PassCounter`（见 §4 映射表），不新开任何写入点。
3. 解析走云端代理函数 `xiange-chat`（Supabase Edge Function），OpenRouter key 只存在云端，App 与仓库里没有任何 key（开源红线）。

### 非目标（明确不做，防范围蔓延）

1. 「学到了什么 / 没学什么」的学习笔记——第二期，本版连入口都不预留假装。
2. 开放式聊天：函数只做「解析记遍数」一个固定任务，不转发闲聊（既是产品口径，也是安全口径，见 §6）。
3. 落账撤销 / 改账历史：本版不做撤销按钮，记错了用现有步进器手动改（二期候选，见 §9）。
4. 整本「改成 N 遍」（绝对值）：整本各篇现值不同，语义不唯一，本版只支持整本相对增减；单篇绝对值支持（见 §5）。
5. 半遍、小数遍数：遍数账本是整数口径，不支持则反问（见 §5 样例 19）。

---

## 2、交互流程

### 入口与对话层

1. 气泡：首页（MainActivity）、篇目页（ChapterListActivity）右下角悬浮，位于底部迷你播放条**上方**（播放条高度 + 16dp 间距），不遮挡播放条按钮。阅读页是否放，待拍板（§9 第 1 条，推荐不放）。
2. 样式守东方极简：米白圆钮、墨色气泡线条图标、无文字标签；与现有页面同一套配色（米白 #F7F3EC／墨青黑 #1F2F2A／朱砂红仅用于确认卡的确认钮一点）。
3. 点开为底部升起的对话层（约屏高 2/3），标题「记遍数」宋体大字，下方对话流，底部输入框＋发送钮。不跳新 Activity，关掉回到原页面原位置（与「恢复上次位置」口径不冲突）。

### 一次记账的完整流程

```
用户输入一句话
→ App 先查网：无网 → 对话里明示「现在没网，这句先替你留着」，草稿存本地（见下），不发送、不假装已记
→ 有网 → App 把发给 xiange-chat
→ 函数返回三类结果之一：
a. ops（可落账操作清单）→ App 本地校验（书/篇 id 必须在本地目录内、数值合法）→ 渲染确认卡
b. clarify（反问）→ 对话里显示问题，用户补充后重发（带上下文）
c. unparsable / error → 对话里大白话说明没听懂或服务暂时不可用，不落任何账
→ 用户在确认卡上点「确认记账」→ App 逐条调 PassCounter 落账 → 对话里回执「已记上：……」
→ 点「取消」→ 整卡作废（多条操作同进同退，不落一半）
```

### 确认卡字段（每条操作一行，App 用结构化字段本地拼装，不用模型给的摘要文案，防模型幻觉污染展示）

| 字段 | 来源 | 例 |
|---|---|---|
| 书名 | 本地目录按 bookId 查 | 《论语》 |
| 篇名 / 整本 | 本地目录按 chapterIndex 查；整本操作显示「全书 N 篇」 | 陽貨篇 / 全书 20 篇 |
| 日期 | op 的 ISO 日期转人话 | 今日 / 昨日（12 月 2 日） |
| 动作 | mode＋value：`+N 遍`、`−N 遍`、`改为 N 遍` | +2 遍 |
| 落账预览 | App 读 ChapterStatsStore 现值算出 | 今日 3 遍 → 5 遍（整本操作显示整本今日遍数派生值的前后变化） |

卡底两钮：「确认记账」「取消」。落账后回执行带实际落账后的数值（再读一次账本回显，不拿预览值冒充结果）。

### 草稿与上下文

1. 输入草稿存 SharedPreferences（reader_prefs 同域新键），进程被杀、无网、误关对话层都不丢；发送成功后清空。
2. 对话上下文只存本机（最近 10 轮），供指代消解（「它再加一遍」里的「它」）；不上云存档。是否如此办理列 §9 第 3 条待拍板。

---

## 3、云端函数设计：xiange-chat

### 形态（照知行已验证的套路）

1. 位置：与知行同一个 Supabase 项目（knowdo，新加坡 ap-southeast-1）新增 Edge Function，名 `xiange-chat`，单文件 `index.ts`（Deno/TypeScript），非流式 JSON 请求/响应（解析任务不需要 SSE）。
2. 先例（已在知行仓库核实，见文末「事实来源」）：
- 知行聊天通道 `ChatClient.java`：App → Edge Function `chat-proxy` → OpenRouter；请求带 Supabase 授权头（apikey＋用户 JWT）；key 只在 Supabase secrets；App 代码里不出现任何模型名。
- 知行守卫终判 `SemanticJudge.java`：云端走 Edge Function `glm-judge`，上游与模型名全在服务端，App 只传文字、只收结论。
- 知行「解析任务线」已有路由先例：服务端固定用 qwen/qwen3-32b 做解析类任务、请求带 `data_collection=deny`（task-timer CHANGELOG v2.2.0 条）。本函数照此：**解析模型在服务端固定、可经环境变量换，App 无感**。
3. 与知行通道的两点差异（设计上明示）：
- 弦歌**没有账号体系**，没有用户 JWT 可带，只能带 anon key（访客牌，本就可公开）→ 补偿措施是更严的限速＋更窄的任务口（见 §6）。
- 函数**不连数据库、不读 service_role**：平台自动注入的环境变量（含 service_role）本函数代码一律不读取、不建数据库客户端。函数手里只有 OpenRouter key 一把钥匙，被攻破的损失上限就是 OpenRouter 额度。

### 请求契约（App → 函数）

```json
POST /functions/v1/xiange-chat
Headers: apikey: <anon key>, Authorization: Bearer <anon key>, Content-Type: application/json

{
"text": "陽貨昨天读了两遍，今天再加一遍",
"today": "2026-12-03",
"catalog": [
{"bookId": "daxue", "title": "大学", "chapters": [{"index": 0, "title": "第1节"}, "...共12节"]},
{"bookId": "zhongyong", "title": "中庸", "chapters": [{"index": 0, "title": "第1节"}, "...共24节"]},
{"bookId": "lunyu", "title": "论语", "chapters": [{"index": 0, "title": "学而"}, {"index": 16, "title": "陽貨"}, "...共20篇"]}
],
"context": [
{"role": "user", "text": "……上一轮原话……"},
{"role": "assistant", "text": "……上一轮反问……"}
],
"stickyBookId": "lunyu"
}
```

目录由 App 按本地书库生成（篇名以 App 内实际篇题为准；大学/中庸无篇题时用「第N节」占位，与 App 列表显示一致）。目录随请求发，函数不硬编码书目——以后加书不用改函数。

### 响应契约（函数 → App）

可落账：

```json
{
"status": "ok",
"ops": [
{"bookId": "lunyu", "scope": "chapter", "chapterIndex": 16, "date": "2026-12-02", "mode": "delta", "value": 2},
{"bookId": "lunyu", "scope": "chapter", "chapterIndex": 16, "date": "2026-12-03", "mode": "delta", "value": 1}
]
}
```

需反问（任一部分有歧义则整单反问，不出半张卡）：

```json
{ "status": "clarify", "question": "你说的第 17 篇，是《论语》的陽貨篇吗？"}
```

听不懂 / 非记账内容：

```json
{ "status": "unparsable", "message": "这句我没听出要记哪本书哪一篇，可以像这样说：《论语》陽貨加两遍"}
```

服务异常（上游失败、限速命中等）返回非 200 ＋ `{ "error": "friendly 文案"}`，App 只展示大白话，不露原始错误。

字段约束（函数与 App 双边校验）：`scope` ∈ chapter/book；`mode` ∈ delta/set；set 只允许 scope=chapter；`value` 为整数，delta ∈ [−99, 999]、set ∈ [0, 999]；`date` 不得晚于 today、不得早于 today−2 天（本版只认今日/昨日/前天，见 §5 与 §9 第 2 条）；bookId/chapterIndex 必须命中请求里的 catalog。任一不合 → 函数改出 clarify，App 侧再验一遍，不合直接丢弃并提示。

### 系统提示词要点（固定在函数里，不随请求变）

1. 身份一句话：你是诵读记账解析器，只把用户的话翻成记账操作 JSON，不聊天、不解释、不输出 JSON 以外的任何字符。
2. 只依据请求 catalog 里有的书与篇做映射；篇名简繁互认（陽貨＝阳货）；「第 N 篇/节」按 catalog 顺序（从 1 数起）；书没说时先用 stickyBookId 与上下文，再不行反问。
3. 数字：中文数字（一、两、十一、二十一……）与阿拉伯数字都转整数；没说遍数默认 1；模糊量词（几遍、好几遍）必须反问。
4. 动作：「读了/加/再记」＝delta 正数；「减/多记了/记多了」＝delta 负数；「改成/其实是/应该是 N 遍」＝set（仅单篇）；整本说 set 时反问。
5. 日期：没说＝today；昨天/前天按 today 推算成 ISO 日期写进 op；更早或含糊（前几天）反问。
6. 一句多事拆成多条 ops；任一部分拿不准，整单 clarify，问题要具体（问到书、篇、数哪一项缺什么）。
7. 与记账无关的话（问天气、闲聊、让写文章）一律 unparsable 并给一句记账说法示例。

### Secrets 与环境变量清单

| 名 | 必需 | 说明 |
|---|---|---|
| `OPENROUTER_API_KEY` | 是 | 唯一钥匙。注意 Supabase 的 secrets 是**项目级**：若知行 chat-proxy/glm-judge 已在同项目设过同名 secret，本函数直接读到、无需用户再交一次——部署时先查（见 §8） |
| `XIANGE_CHAT_MODEL` | 否 | 解析模型 id，默认在代码里定一个便宜且中文强的（先例 qwen/qwen3-32b 一档）；换模型只改环境变量、不发 App 版 |
| `XIANGE_RATE_PER_MIN` / `XIANGE_RATE_PER_DAY` | 否 | 限速阈值覆盖，默认 10/分、100/天（见下） |

上游请求强制带 `provider.data_collection = "deny"`（与知行守卫终判同口径：供应商可传数据、不许留存训练）；temperature=0；要求上游只回 JSON，函数侧做 JSON 解析＋schema 校验，失败自动重试一次（换同一模型重问），仍失败回 unparsable。

### 限速方案（如实标注强度）

1. 函数内按来源 IP 做滑动窗口计数：默认每分钟 10 次、每天 100 次，超限回 429＋友好文案。
2. 强度说明：Edge Function 是无状态多实例，内存计数只是**尽力而为**（best-effort），挡得住随手滥用、挡不住分布式硬刷——所以必须有第二道硬闸：**用户在 OpenRouter 后台给这把 key 设月度消费上限**（部署步骤里列明，见 §8），最坏损失被上限封顶；且 key 可随时在云端换掉止血、App 不用发版。
3. 函数不写数据库存计数（守「不连数据库」口径）；将来若真出现滥用，再议加计数表，不在本版。

---

## 4、App 侧改动面

### PassCounter 映射表（已读代码核实，签名见文末）

| AI 操作 | 落账调用 | 说明 |
|---|---|---|
| 单篇相对增减 · 今日 | `PassCounter.manualAdjustChapterToday(bookId, chapterIndex, delta)` | 现有方法，步进器/改数弹框同款入口 |
| 单篇相对增减 · 昨天/前天 | **新增** `PassCounter.manualAdjustChapter(bookId, chapterIndex, LocalDate day, int delta)` | 内部调 `ChapterStatsStore.adjustChapterToday(bookId, idx, day, delta)`——该 store 方法本就带 date 参数（现签名已核实），现有 `manualAdjustChapterToday` 改为转调新方法（day＝今日），写入口仍唯一、红线不破 |
| 整本相对增减 · 今日 | `PassCounter.manualStepWholeBook(bookId, chapterCount, delta)` | 现有方法：每一篇同增减 delta，单篇下限 0 由账本保证 |
| 整本相对增减 · 昨天/前天 | **新增** `PassCounter.manualStepWholeBookOn(bookId, chapterCount, LocalDate day, delta)` | 与上同理，循环内传 day |
| 单篇绝对值（改成 N 遍） | 无 setter——App 侧算 `delta = N − ChapterStatsStore.chapterToday(bookId, idx, day)`，再调上面的增减入口 | 与 `ChapterTodayEdit` 既有口径完全一致（目标值−现值、下限 0），不新开写路径 |
| 整本绝对值 | 不支持 → 函数侧反问 | 见 §1 非目标 4 |

`recordManualFinish`、`commit/commitAll` 是自动记账与「手动读完」路径，AI 路径**不用**。

### 新增文件

| 文件 | 职责 |
|---|---|
| `app/src/main/java/com/ti/songdu/AiChatClient.java` | 网络客户端：组请求（目录、日期、上下文）、POST 函数、解析响应 JSON、错误转大白话；照知行 ChatClient 的形态（后台线程＋主线程回调），但非流式。函数 URL 与 anon key 写在 `StoreConfig.java` 同级的新常量类 `AiChatConfig.java`（只放 URL 与访客牌，无任何真钥匙） |
| `app/src/main/java/com/ti/songdu/AiPassPlanner.java` | 纯逻辑（无 Android 依赖，桌面 harness 直驱，照 ChapterTodayEdit 先例）：响应 JSON → 校验后的 `PlannedOp` 清单；set 模式算 delta；确认卡预览值计算；非法响应一律拒绝 |
| `app/src/main/java/com/ti/songdu/AiChatPanel.java` | 对话层 View 控制器：消息流、输入与草稿存取、确认卡渲染、落账调用与回执；被首页/篇目页共用 |
| `app/src/main/res/layout/panel_ai_chat.xml` | 对话层布局（消息列表、确认卡容器、输入行） |
| `app/src/main/res/layout/fab_ai_chat.xml`（或并入下条两布局） | 气泡钮布局 |

### 改动文件

| 文件 | 改动 |
|---|---|
| `MainActivity.java` ＋ `activity_main.xml` | 首页挂气泡（迷你播放条上方）＋对话层容器；播放条显隐时气泡跟随让位 |
| `ChapterListActivity.java` ＋ `activity_chapter_list.xml` | 篇目页同挂气泡与对话层（stickyBookId 默认本页的书） |
| `PassCounter.java` | 新增两个带日期入口（上表），旧两方法转调，语义不变 |
| `SettingsActivity.java` | 加「AI 记遍数」开关（默认开；关掉则气泡不显示）＋一行说明（解析经云端、key 不在手机里） |
| `WhatsNew.java` ＋ `CHANGELOG.md` | 按仓规矩写本版条目与更新弹框文案 |
| `tools/ai_chat_harness/` | 新增解析/落账映射 harness（见 §7） |

阅读页 `ReaderActivity.java` 本版**不动**（待拍板 §9 第 1 条）。

---

## 5、语义口径与样例表

### 口径（先定规则，再看样例）

1. **整本 vs 单篇**：点到篇（篇名/序号）＝单篇；只点书名＝整本（该书每一篇同增减，沿用 manualStepWholeBook 语义，与首页整本步进器同口径）。
2. **相对 vs 绝对**：「加、读了、再来」＝相对增减；「改成、其实是、应该是」＝绝对值（仅单篇）；没说遍数默认 1 遍。
3. **日期**：默认今日；支持昨天、前天（ISO 日期落 op）；更早或含糊 → 反问。本条是否纳入 v1 见 §9 第 2 条（推荐纳入）。
4. **指代**：书名全称/简称（《论语》＝论语）；篇名简繁互认；「第 N 篇」按该书 catalog 顺序、从 1 数；「最后一篇」＝该书末篇；只说序号没说书 → 先用上下文粘性书（当前页面书／上一轮提到的书），仍定不了 → 反问。大学/中庸的单位口头常说「节/章」，与「篇」同映射到 chapterIndex。
5. **数字**：中文数字与阿拉伯数字都认；「两」＝2；遍数必须为正整数（set 可为 0）。
6. **歧义处理**：缺书、缺篇、缺数、序号越界、整本 set、半遍——一律 clarify 反问，**绝不猜测落账**；反问要指出缺的是哪一项。

### 样例表（话术 → 操作；日期以 today＝2026-12-03 为例）

| # | 用户话术 | 解析结果 |
|---|---|---|
| 1 | 今天《大学》读了 3 遍 | 整本 daxue，今日，delta +3（manualStepWholeBook） |
| 2 | 陽貨减一遍 | 单篇 lunyu/陽貨（index 16），今日，delta −1 |
| 3 | 学而读了两遍 | 单篇 lunyu/学而，今日，delta +2（篇名唯一属论语，可定书） |
| 4 | 论语第 17 篇加一遍 | 单篇 lunyu index 16（第 17 篇＝陽貨），今日，delta +1 |
| 5 | 中庸昨天读了一遍 | 整本 zhongyong，2026-12-02，delta +1 |
| 6 | 大学第三节今天读了 2 遍 | 单篇 daxue index 2，今日，delta +2 |
| 7 | 陽貨其实是 5 遍，改一下 | 单篇 lunyu/陽貨，今日，set 5 → App 算 delta＝5−现值后调增减入口 |
| 8 | 昨天陽貨多记了一遍 | 单篇 lunyu/陽貨，2026-12-02，delta −1（「多记了」＝减） |
| 9 | 大学读了两遍，中庸读了一遍 | 两条 ops：整本 daxue +2、整本 zhongyong +1，同一张确认卡 |
| 10 | 论语读完了 | 整本 lunyu，今日，delta +1（没说遍数默认 1） |
| 11 | 最后一篇再加一遍（上下文书＝论语） | 单篇 lunyu index 19（尧曰），今日，delta +1 |
| 12 | 它再加一遍（上一轮刚记完陽貨） | 沿上下文指陽貨，今日，delta +1；无上下文 → clarify |
| 13 | 读了三遍 | **clarify**：没说哪本书哪一篇 → 反问书名 |
| 14 | 第 3 篇读了 1 遍（无上下文、当前不在任何书页） | **clarify**：序号缺书 → 反问是哪本书的第 3 篇 |
| 15 | 读了好几遍大学 | **clarify**：「好几遍」是模糊量 → 反问具体几遍 |
| 16 | 大学改成 3 遍 | **clarify**：整本不能设绝对值 → 说明原因，请改说「加/减几遍」或逐篇改 |
| 17 | 前几天把中庸读了一遍 | **clarify**：「前几天」定不了日期 → 反问是昨天还是前天（本版只记到前天） |
| 18 | 陽貨读了二十一遍 | 单篇 lunyu/陽貨，今日，delta +21（中文数字） |
| 19 | 学而读了半遍 | **clarify**：遍数按整数记，半遍记不了 → 说明并请确认是记 0 还是先不记 |
| 20 | 今天天气怎么样 | **unparsable**：与记账无关 → 回一句记账说法示例，不落账 |

---

## 6、安全与隐私

1. **key 的位置**：OpenRouter key 只在 Supabase 函数 Secrets（项目级）里；App、仓库、安装包里只有函数 URL 与 anon key（访客牌，设计上可公开）。拆包能拿到的上限是「喊传达室干活」的资格，不是钥匙。
2. **三道闸**（用户已拍板）：①函数内限速（§3）；②函数只做固定解析任务、固定系统提示词、输出严格 JSON，蹭到也当不了万能聊天口；③OpenRouter 后台给 key 设月度消费上限，损失封顶。三道闸之外加一条：函数不读 service_role、不连数据库（§3），被攻破碰不到任何用户数据。
3. **数据走向**：用户原话会经函数到达 OpenRouter 的模型供应商——请求强制 `data_collection=deny`（不许留存训练，与知行守卫同口径）；函数侧不落任何日志记录原话（只打计数日志）；对话上下文只存用户本机。设置页与首次打开对话层时各有一句提醒：这里适合记诵读遍数，别说敏感私事。
4. **前置检查项（开工前必做）**：核查知行 knowdo 项目**每一张表**的 RLS 是否开启、策略是否为「仅本人」（auth.uid() 与行内 user_id 一致才可读写），逐表列清单报用户；发现没开或过宽的先报、不擅自改。本项与 xiange-chat 本身无关（函数不连库），是借这次上云顺手把既有项目的锁核一遍。

---

## 7、测试计划

1. **解析映射 harness（桌面，照 tools/ 既有 harness 形态）**：`AiPassPlannerHarness` 喂固定响应 JSON fixture，断言产出的 PlannedOp 与应调的 PassCounter 方法/参数逐条一致（含 set→delta 换算、整本展开、非法响应拒绝）；目标 ≥30 条，覆盖 §5 样例表全部 20 条的 App 侧一半。
2. **函数契约联测（部署后、发版前）**：用 §5 样例表 20 条原话逐条打 staging 调用（xiange-chat 先以同名函数部署即测），记录原话→响应→期望三元组存 `tools/ai_chat_harness/golden_v1390.tsv`；通过标准：ok 例 ops 全对、clarify/unparsable 例状态对；模型或提示词每次改动后重跑。
3. **落账回归**：现有 harness 全套必须保持绿灯（Pass、ChapterStat、NoteCue 等）；`tools/check_single_writer.sh` 必须绿灯（AI 路径只准经 PassCounter 写入，新增两入口在 PassCounter 内部，不算新写入点，但要同步更新基线说明）。
4. **真机验收清单（发版时随附）**：有网记一条整本＋一条单篇＋一条昨天补记，确认卡数值与落账回执对得上；断网发一句，草稿保留、联网后可发；设置关开关，气泡消失；气泡不挡迷你播放条播放/暂停钮。

---

## 8、排期与前置条件

顺序（v1.38.0 发布后启动）：

| 步 | 内容 | 前置 |
|---|---|---|
| 0 | knowdo 项目 RLS 逐表核查（§6.4），清单报用户 | 能读到项目配置 |
| 1 | xiange-chat 函数开发＋部署＋契约联测（§7.2） | **Supabase 访问令牌**：Drive 部署文档里的旧 PAT 已于 2026-11-25 实测失效（401）；部署前需用户在 Supabase 后台生成新 PAT 经安全路径交付，或由用户本人在控制台侧部署。部署时先查项目级 secrets 是否已有 `OPENROUTER_API_KEY`（知行通道若已设则直接复用，用户无需再交 key）；没有再请用户经安全路径提供 OpenRouter key 并 `supabase secrets set` |
| 2 | App 侧开发（AiChatClient/AiPassPlanner/AiChatPanel＋两页面挂载＋PassCounter 日期入口＋设置开关） | 第 1 步契约冻结 |
| 3 | 联调＋harness＋单写检查全绿 → 助理复核 diff | — |
| 4 | 发版 v1.39.0（版本号 +0.1：成形新功能；vc 顺延），走既有四通道 | 真机验收清单随附 |

---

## 9、待用户拍板项（4 条，各附推荐）

1. **阅读页放不放气泡**——推荐**不放**（v1 只上首页与篇目页）。理由：阅读页是沉浸场景、底部已有播放控件、误触成本高；记遍数多发生在读完一篇/一本之后，回到篇目页或首页再记不迟。二期若用户高频在阅读中途要记，再加。
2. **昨天/前天补记进不进 v1**——推荐**进**。理由：账本 store 层本就支持任意日期（adjustChapterToday 带 date 参数），PassCounter 只需加两个带日期的转调入口，成本小；而「昨晚读的今早补记」是高频真实场景，砍掉它功能就残了。
3. **对话上下文存不存本机**——推荐**存最近 10 轮、只存本机**，设置里给一键清空。理由：没有上下文，「它再加一遍」这类指代全得反问，体验差一截；只存本机、不上云，隐私代价可控。
4. **确认卡之外要不要「刚记错了」的纠正说法**——推荐 **v1 不做撤销**，但在回执里固定带一句「记错了可用首页步进器改」。理由：撤销要动对账与去重语义，按系统性修复铁律不做半截子；先让确认卡把错挡在落账前。

---

## 事实来源（本文动笔前已逐项核实）

- `PassCounter.java`（songdu-player，v1.37.0 收口注释）：公开方法 `commitAll(List<PassMonitor.Event>)`、`commit(Event, LocalDate)`、`recordManualFinish(Track, String, int)`、`manualAdjustChapterToday(String bookId, int chapterIndex, int delta)`、`manualStepWholeBook(String bookId, int chapterCount, int delta)`；后两者内部调 `ChapterStatsStore.adjustChapterToday(bookId, idx, LocalDate, delta)`——store 方法签名本就带日期。
- `ChapterStatsStore.java`：`chapterToday(bookId, idx, today)`、`adjustChapterToday(bookId, idx, date, delta)` 等读/写口径如 §4 所引。
- `ChapterTodayEdit.java`：绝对值改数既有口径＝「目标值 − 今日现值」为增量，与 §4 映射一致。
- 知行通道（task-timer 仓库）：`ChatClient.java` 文件头注释（App → Edge Function chat-proxy → OpenRouter、授权头、key 只在 secrets、App 不出现模型名）；`SemanticJudge.java` 文件头注释（glm-judge 云端终判形态）；CHANGELOG v2.2.0 条（解析任务线 qwen/qwen3-32b＋data_collection=deny 路由先例）；CHANGELOG 部署前置条（secrets set OPENROUTER_API_KEY 后 deploy 的流程先例）。
- 注意：glm-judge / chat-proxy 两函数的服务端源码**不在** task-timer 仓库内（`supabase/functions/` 下只有 accountability-mail），系控制台侧部署；xiange-chat 按其客户端契约与部署形态设计，函数本体为新写，不存在「复制现成代码」一说。

# v1.42.0 任务清单：v2 地基（chat 改 tool calling 架构）

设计：`DESIGN-V2.md` §2、§3、§5、§6；路线图：`ROADMAP-V2.md`。
范围纪律：记遍数行为与 v1.39.0 等价、不新增能力；函数不部署（随发版走 PAT）；
不发版、不打 tag（等 Muse 复核后另行指令）。

## 函数侧（supabase/functions/shixi-chat/）

- [x] 新增 `contract.ts`：单 strict tool `propose_pass_action`（action＝record／clarify／show_list／none），全字段 required＋additionalProperties:false、nullable 表达可选、字段含义写进 description
- [x] 临时序号：catalog 下发 bookRef（书）／chapterRef（篇，全目录统一递增），模型只能回填序号；校验含「chapterRef 必须属于 bookRef 那本书」
- [x] `validateArgs`：结构＋业务双校验（scope／mode／value 范围、整本禁 set、日期限今日起三天、clarify 须有具体反问、show_list 的 listKind 与 bookRef 配套），通过产出 ref 形态 proposal
- [x] `buildSystemPrompt`：短规矩（只讲判断）＋目录清单（带序号）拼入＋stickyBookRef 提示
- [x] `contract.test.ts`：node --test 同形态契约测试（schema 形状、validateArgs 正反例、parseArgs）
- [x] `index.ts` 改写：请求清洗（messages ≤12 轮、单条 ≤4000 字、catalog 硬钳、today 校验、stickyBookRef 须在目录内）；模型链 gpt-oss-120b → qwen3-32b（`SHIXI_CHAT_MODEL` 覆盖口保留）；tool_choice 强制单 tool、parallel_tool_calls=false、max_tokens 1500、超时 30 秒、data_collection=deny、不用 require_parameters（知行实测教训）
- [x] 重试纪律：每线首调＋校验回喂重试 1 次；校验连败 fail-closed（200＋ok:false）；上游错／无 tool 调用才换线；IP 限速沿用 v1（10/分、100/天，best-effort 如实标注）；日志只打计数

## App 侧

- [x] `AiPassPlanner` 改 v2 契约：请求组装（messages＋带序号 catalog＋stickyBookRef＋today）；响应解析（ok/action/reply/proposal → OK／CLARIFY／UNPARSABLE／LIST／INVALID）；ref→bookId/chapterIndex 映射；业务校验、set→delta、落账预览口径与 v1 逐字不变
- [x] `AiPassPlanner.revalue`：确认卡改数后的 delta／after 重算（纯逻辑，harness 直驱）
- [x] `AiChatPanel`：清单卡渲染（书目／篇目，行内带本地拼装的篇数／今日遍数）；pending 待定状态（新一句话或关面板即作废旧卡，Claude Q3 口径；确认卡同样受「一次至多一卡未决」约束）
- [x] 清单点选：点选成句（「我选的是《论语》陽貨篇」）作为新一轮用户话重走解析，确认卡路径不变
- [x] 确认卡卡内改数：点 op 行弹遍数编辑（复用 AlertDialog 口径），改完经 revalue 重算预览；确认钮防重复点击（落账后立即置灰，Claude 扩展设计 §7 提醒项）
- [x] `AiChatClient`：读超时放宽到 90 秒（双模型线最坏耗时），其余失败五态口径不变

## 测试与版本准备

- [x] `AiPassPlannerHarness` 迁移到 v2 契约并扩用例（ref 映射、show_list、none、ok:false、跨书 chapterRef 等反例），输出存 `harness_output_v1420.txt`
- [x] golden 用例扩充为 v2 形态 `golden_v1420.tsv`（联测用，待函数部署后跑；v1 的 `golden_v1390.tsv` 留作历史记录不动）
- [x] 全量回归＋`tools/check_single_writer.sh` 绿灯（本版不触记账写路径，基线未动）
- [x] `build-manual.sh` 全量构建通过，aapt badging 实测 versionCode 67 / versionName 1.42.0（APK 43148606 B，md5 86416021c5192ed709c4f4faf5b03c75）
- [x] CHANGELOG 草稿条目（未发布口径）＋WhatsNew 条目；版本号升到 67 / 1.42.0（未打 tag）
- [x] 本地提交四笔（docs／函数／App／版本准备），不 push、不打 tag，等 Muse 复核

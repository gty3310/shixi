# LLM 共享基线（弦歌 shixi-chat）

与知行 task-agent 共用同一线上模型链的基线记录（口径来源：`DESIGN-V2.md` §4、
Claude 评审 Q5）。一边想改基线：先在本边灰度并通过本边 golden，再同步另一边
的基线文件并跑另一边 golden，两边都绿才算「共享基线」升级。

## 当前基线（2026-12-05）

| 项 | 值 |
|---|---|
| 模型链 | `openai/gpt-oss-120b` 优先 → `qwen/qwen3-32b` 兜底（逐个尝试） |
| 上游 | OpenRouter（同一账号、同一把 key，只存 Supabase 项目级 Secrets） |
| provider 约束 | `data_collection: "deny"`；**不用** `require_parameters`（知行 2026-12-05 实测：它把端点筛到零、上游回 404，已去掉；合规靠校验＋重试＋fail-closed） |
| 输出纪律 | strict tool calling（单 tool）、`parallel_tool_calls: false`、`max_tokens: 1500`、上游超时 30 秒 |
| 重试纪律 | 每条模型线：首调＋校验失败回喂重试 1 次；校验连续不过 fail-closed，不换线硬凑；上游错误／无 tool 调用才换下一条线 |
| 独立覆盖口 | `SHIXI_CHAT_MODEL` 环境变量（设了则只走该单模型）；动用须在变更记录里写明理由与回收时间 |
| 日志纪律 | 只打计数与阶段（stage/model/action），不记录用户原话 |

## 验证记录

| 日期 | 侧 | 内容 | 结果 |
|---|---|---|---|
| 2026-12-05 | 知行 | task-agent 上线形态（v2.21.1）：同链、同纪律 | 已上线运行 |
| 2026-12-05 | 弦歌 | v1 单模型 qwen3-32b golden 联测（旧三态契约） | 7/7（`tools/ai_chat_harness/golden_v1390.tsv`） |
| 待部署 | 弦歌 | v1.42.0 改走本基线模型链＋tool 契约，golden v2 联测 | 未跑（函数未部署，部署后按 `tools/ai_chat_harness/golden_v1420.tsv` 补跑） |

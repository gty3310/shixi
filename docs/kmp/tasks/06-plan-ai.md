状态：待做
依赖：04

# 06 计划与 AI 记遍数

`PlanData`、`PlanEngine`；`AiSuggestionRouter`、`AiChatConfig`；`AiPassPlanner`、`AiPhraseTemplate`、`AiSuggestionEngine`、`AiSuggestPlanner`。

后四个互相引用，要在同一次提交里一起转。建议先交计划两类，再交 AI 这批。

## 注意

- `PlanData.addManual` 是被单写检查看守的写入点，方法名不许改。
- `AiPassPlanner` 只产出待确认的操作，不记账。保持这样。
- 发给云端的请求 JSON 字段不许变，云端函数已上线。

## 验收

PlanHarness、AiPassPlannerHarness、AiSuggestionHarness、PlaylistHarness 全过。

## 交接

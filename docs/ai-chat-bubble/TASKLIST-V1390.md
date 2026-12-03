# v1.39.0 开发 task list（AI 聊天气泡本体，不含 §2A 建议消息）

规格：docs/ai-chat-bubble/DESIGN.md（§2 交互／§3 函数契约／§4 改动面／§5 语义／§6 安全／§7 测试／§9 定稿口径）

- [x] 1. PassCounter：新增带日期入口 manualAdjustChapter / manualStepWholeBookOn，旧两方法转调（写入点计数不变、单写基线不动）
- [x] 2. AiChatConfig ＋ AiChatSecrets 构建注入（ai_chat_key.txt，gitignore；缺失时空串＝未开通）；build-manual.sh 同步生成；.gitignore 补 ai_chat_key.txt
- [x] 3. AiPassPlanner（纯逻辑）：请求 JSON 组装、响应三态解析、双边校验（§3 字段约束）、set→delta 换算、确认卡预览值（before/after）计算
- [x] 4. AiChatClient：HttpURLConnection 非流式 POST、离线判定、错误转大白话、未配置/未部署状态区分
- [x] 5. AiChatPanel ＋ panel_ai_chat.xml：底部升起对话层、消息流、确认卡（本地拼装字段、确认/取消、决定后换回执行）、草稿（reader_prefs 新键）、上下文最近 10 轮本机存、首次打开隐私提醒、无网明示保留草稿
- [x] 6. 悬浮钮：quandian-icon-final.png 缩放入 drawable-nodpi、圆形裁切；首页（播放条上方、跟随让位）＋篇目页挂载；阅读页不放；落账后回调宿主刷新
- [x] 7. SettingsActivity：「AI 记遍数」组——开关（默认开）＋说明＋清空对话（上下文＋草稿）
- [x] 8. supabase/functions/xiange-chat/index.ts：固定系统提示词、严格 JSON 三态、data_collection=deny、IP 限速 best-effort（注释如实）、只读 OPENROUTER_API_KEY、不连库不读 service_role
- [x] 9. 函数部署尝试：核查 CLI／令牌可用性；不足则记录卡点，不反复试错；部署成功才跑 golden 联测
- [x] 10. tools/ai_chat_harness：AiPassPlannerHarness ≥30 条（§5 样例 App 侧一半＋非法响应反例＋请求组装）
- [x] 11. 全量既有 harness 回归＋check_single_writer.sh 绿灯
- [x] 12. 版本号 1.39.0／vc64（build-manual.sh 两处）；CHANGELOG [1.39.0]＋WhatsNew 条目（真机未验、函数部署状态如实）
- [x] 13. 构建 APK，报 size/md5/sha256 与 aapt 版本号；按文件名 git add 提交（不 push、不打 tag）

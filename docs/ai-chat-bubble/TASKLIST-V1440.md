# v1.44.0 任务清单：聊天层悬浮小框＋回复操作排＋斜笔三星图标

设计：用户 2026-12-05 晚定版（悬浮框形态、Messenger 式气泡）、2026-12-06 晨
纠正（AI 回复带 ChatGPT 式操作排——用户原话本意即「这些都很重要」，原任务书
「不要操作排」作废）；图标为用户 2026-12-05 选定的「斜笔三星」定稿。
范围纪律：不发版、不 push、不打 tag、不部署函数；基于本地栈（栈顶 v1.43.0
版本准备 1a4928e）叠提交。

## 用户定版口径

- 点气泡后不开整页：底部悬浮圆角长方形框，四边留白露出原页面背景，
  圆角＋阴影，点框外收起，高度约屏幕六成；键盘弹起时框跟随抬升。
- 框内学 Facebook Messenger：消息气泡化（己方靠右、AI 靠左）、底部输入栏
  ＋圆形发送钮。
- 每条 AI 回复带一行小操作钮（ChatGPT 式排法：小图标、低调灰调）：
  播放（小喇叭）／复制／点赞／点踩；用户自己的消息不带这排。
- 图标换「斜笔三星」定稿；路线图原 v1.44.0 起版本顺延一位。

## 聊天层形态（呈现层，逻辑不动）

- [x] `panel_ai_chat.xml`：sheet 加左右 16dp、底部 16dp 边距；背景换圆角
  24dp 的 `chat_sheet_bg`（白底＋细边）＋ elevation 阴影；scrim 改透明
  （背景全露出、点击仍收起，沿用现行 scrim 点击→hide）
- [x] `AiChatPanel.show()`：sheet 高度由屏高 2/3 改为 3/5（约六成）
- [x] 发送钮改圆形：44dp 圆钮（`circle_ink` 墨色圆底＋白色 ↑）；输入框
  换胶囊底 `chat_input_bg`（宣纸色底＋细边）；用户气泡换 18dp 圆角墨底
  `chat_bubble_user`（AI 气泡沿用 card_bg 16dp 圆角）
- [x] 清单卡／确认卡／建议 chips 均为面板内 MATCH_PARENT 或横滚容器，
  随小框宽度自适应，不改其逻辑；pending 纪律与 v1.42/v1.43 行为不变
- [x] 键盘跟随：MainActivity、ChapterListActivity 在清单里补
  `windowSoftInputMode="adjustResize"`（此前两页均未声明）——窗口缩高后
  底部锚定的悬浮框随之抬升，输入栏保持可见

## 回复操作排（仅 AI 回复气泡）

- [x] 新增矢量图标五枚（24dp viewport、运行时灰调 tint）：喇叭
  `ic_reply_speak`、停止 `ic_reply_stop`、复制 `ic_reply_copy`、
  点赞 `ic_reply_thumb_up`、点踩 `ic_reply_thumb_down`
- [x] 气泡结构：AI 气泡改纵向容器（气泡＋其下操作行）；操作行四钮
  30dp 触控、6dp 内距，闲置 muted 灰、选中 ink 墨色（点赞/点踩/播放中）
- [x] 播放：经 `ReplySpeaker` 接口发声（见下节）；再点一次停；播放中
  图标换停止钮；收起聊天层（hide）即停
- [x] 复制：全文进剪贴板＋Toast「已复制」
- [x] 点赞/点踩：互斥单选、可再点取消；状态随聊天记录持久化——上下文
  JSON 每条加可选 `fb` 字段（up/down），恢复回放时按条还原；
  无上下文条目的临时气泡（失败提示等）只记内存、本就不回放

## ReplySpeaker 发声接口（前瞻接缝）

- [x] 新增 `ReplySpeaker` 接口＋`SystemTtsSpeaker` 实现（安卓系统 TTS：
  懒初始化、中文优先、语速不干预＝系统默认、QUEUE_FLUSH、utterance
  进度回调复位图标；初始化失败明示「朗读不可用」）
- [x] 面板只依赖接口：用户已定方向——后续专门版本换端侧本地 TTS 模型
  （中英双语、离线）时只换实现，UI 与状态逻辑不动；本版不为此加任何设置项

## 图标替换

- [x] 定稿图入仓存档：`docs/ai-chat-bubble/brush-star-icon-final.png`
  （1600×1600 原稿）；`DESIGN.md` 图标条加改定注记（圈点定稿保留存档）
- [x] 入包图：按现行接入规格（216×216、drawable-nodpi）生成
  `brush_star_icon.png`，首页与篇目页两处 FAB 的 src 换指它；
  `quandian_icon.png` 从 drawable-nodpi 移除（定稿图仍在 docs 存档）
- [x] 角标核查结论：设计稿写的「有建议时钮角加朱砂角标」在现行代码中
  未实现（布局与代码均无角标），故与新图标右下星星无冲突点；如实记录

## 路线图顺延与版本准备

- [x] `ROADMAP-V2.md`：本版插入为 v1.44.0；原 v1.44 笔记/搜句→v1.45、
  v1.45 打卡→v1.46、v1.46 设置→v1.47、v1.47 答疑→v1.48，交叉引用同步；
  序列头加顺延注记；横切事项加 ReplySpeaker/本地 TTS 方向一条
- [x] `build-manual.sh`：versionCode 69 / versionName 1.44.0（aapt2 link
  与 BuildInfo 两处）
- [x] `CHANGELOG.md` 加 1.44.0 未发布草稿条目；`WhatsNew.java` 加条目

## 验证

- [x] 全量回归 harness（各 harness 按其文件头口径跑，输出存
  harness_output_v1440.txt）；函数契约测试（node，本版未动函数、顺带跑）
- [x] `tools/check_single_writer.sh` 绿灯（本版不触记账写路径）
- [x] `bash build-manual.sh` 通过；aapt badging 实测 69 / 1.44.0；
  diff 密钥自查干净
- [x] 未验（如实）：本机无 KVM——悬浮框边距/圆角/阴影、键盘跟随、气泡与
  操作排的实际视觉、TTS 真机发声均待真机验

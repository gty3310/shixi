# v1.37.0 任务清单（2026-11-29 用户下令开工；七件合并一版）

现行 v1.36.0 / vc60 → 本版 vc61 / 1.37.0。红线：遍数单一事实源（手动改数只走
PassCounter 入口）、系统性修复禁止补丁止血（AGENTS.md）。

## 现状摸底（动手前已逐件查实）

1. 标色：阅读页（reader.html）无文本选区标色路径，标记是「点句→原生面板→单句
   上色」（NotesStore per-sentence 存储，flat 下标）。系统长按选区存在（用户截图
   为证），但与标记面板不连通——选了多句，面板仍只认点中的一句。
2. 复制：走 WebView 系统选区复制，ruby 的 <rt> 拼音文本被一并带走。
3. 倍速：SpeedControl.MAX=3.0、SLIDER_STEPS=50；Store.customSpeed 持久化。
4. 恢复位置：只有 per-track positionMs（saveTracks 落盘、playTrack 时续播）；
   「上次的书/篇/阅读句」无任何持久化，冷启动不回位、进阅读页不定位上次句。
5. 步进器：主页篇行有「今日 X 遍」chip（点开弹框）；组头有今日大字＋五档统计
   （缺昨日）；ChapterListActivity 整本 −/＋ 是 pill 按钮、篇行另有补记/−/＋ pill。
   手动改数写入点散在 MainActivity（弹框）与 ChapterListActivity（4 处），
   未走 PassCounter（基线注记「手动改数的写入点不动」为 v1.35 过渡态）。
6. 翻章：chapterStep 对 CONTINUE 章界无动作（位置自然滑入下一章，阅读页靠
   轮询跟随）；轨末 navigateAfterTrackEnd / finishFollowPass 直接跳下一曲。
   阅读页与服务之间没有「章界拦截」通道。
7. 播放钮：UI 各处直读 svc.playing（正文播放器态）。念注时正文被 pausePlayer
   暂停 → playing=false → 钮翻 ▶；跟读 gap 同理。pause()/resume() 已有念注/
   gap 的专门语义，但 toggle() 只看 playing，念注中按钮会走 resume()=跳过注。

## 七件实现计划

1. 多句连选标色（reader.html + ReaderActivity + 新纯逻辑 MarkRange）
   - JS：selectionchange 防抖读选区，两端节点回溯 .s 祖先得句界，整句吸附
     （min..max），Bridge.rangeSelected(first,last)；选区为空/折叠不报。
   - 原生：面板范围态（panelFlat=首句=笔记锚，panelLastFlat=末句）；点色按
     MarkRange.target（锚句已有该色→整段清，否则整段覆盖为该色）逐句
     NotesStore.upsert（各自保留原笔记）＋ JS setMarkRange 一次刷完。
   - 单句点按路径不变。
2. 复制不带拼音（reader.html）
   - copy 事件拦截：克隆选区内容，删 rt、.ntb、#fin 后取纯文本，
     preventDefault + clipboardData 写入，并经 Bridge.copyText 交原生
     ClipboardManager 兜底（同内容）。选区显示/标色不受影响。
3. 倍速 5.0（SpeedControl）：MAX 3.0→5.0，SLIDER_STEPS 按 (MAX-MIN)/STEP
   推导（90）；预设不变；SpeedControlHarness 补 5.0 边界用例。
4. 恢复位置（新纯逻辑 LastPosition 编解码 + SharedPreferences 单串存储）
   - 存：trackId/bookId/篇序/阅读句 flat/播放 posMs。落盘点：ReaderActivity
     句变化与 onPause、PlayerService pause 与切曲（只更新 track/pos 部分由
     Reader 侧字段保留——服务侧写同一串时先读后改）。
   - 恢复：MainActivity 冷启动展开上次书组并滚动到该篇行；ReaderActivity
     无显式跳句 extra 时按 LastPosition 定位上次句（复用 jumpAttempt）；
     播放待播定位沿用 per-track positionMs（已实现，不自动出声）。
5. 步进器（PassCounter 手动入口收口 + MainActivity + ChapterListActivity）
   - PassCounter 新增 manualAdjustChapterToday / manualAddChapter 两个手动
     入口，内部走 ChapterStatsStore 既有口径；MainActivity 弹框、
     ChapterListActivity 全部手动写入点迁入；check_single_writer 基线
     人工复核后重生成（写入点只剩 PassCounter）。
   - 纯逻辑 ChapterTodayEdit.stepAll（整本逐篇 ±1、下限 0）供两处共用。
   - 主页篇行：chip 改步进器「今日 − N + 遍」（字形无框，点数字仍开弹框）。
   - 主页组头：第一行右端放整本步进器（数字=派生平均）；统计行补昨日
     （今日/昨日/本周/上周/本月/总计）；加整本阅读/播放钮；展开收起沿用。
   - 章列表页：整本 −/＋ 改字形夹数字；篇行今日改步进器（代补记/−/＋ pill）；
     页顶加整本统计行与整本阅读/播放钮、展开/收起开关。
6. 自动跟随翻章（PlayerService 章界门 + ReaderActivity 弹框）
   - 服务：chapterGateArmed（阅读页在前台且为当前曲时置位）；pendingAdvance
     （kind/fromTrack/endedChapterLocal）。拦截点：chapterStep 的 CONTINUE
     章界（非末章）、轨末去向为 NEXT_IN_BOOK/FIRST_OF_BOOK/同书 ADVANCE/
     章节书 RESTART_SELF 时。单章循环 WRAP 不拦截；chapterPlayback 停章不拦。
   - 拦截时先记账（既有 commit 已完成）再暂停在章尾、存 pending、notifyState。
   - ReaderActivity 轮询见 pending → PopupWindow 小弹框（文案＋重读本章/
     暂停于此），1.5 秒无操作 → svc.confirmChapterAdvance()；重读 →
     svc.rereadChapter()；暂停于此 → svc.holdChapterAdvance()。
   - 确认后：篇内（单轨多章）服务 seek 到下一章首并续播，阅读页 setCur 到
     下一章首句；跨曲（论语）服务 playTrack 下一曲，阅读页切换到新曲阅读页
     并定位首句。跟读轨末（finishFollowPass）同走此门。
7. 播放钮状态统一（PlayerService 会话级状态单一出处）
   - 新增 isSessionPlaying()：playing || 念注中且 noteWasPlaying ||
     跟读 gap 中且 !followGapPaused。toggle() 改按会话态分流 pause/resume。
   - UI 读口切换：ReaderActivity 底栏钮、MainActivity 播放条与篇行/卡片钮、
     OverlayController 图标、syncSession 播放态。跟随门边沿判定仍读原始
     playing（口径不动）。焦点被抢走既有 pause() 路径，playing=false 且无
     念注/gap 会话 → 会话态自然为假，钮翻暂停，GAIN 后 resume 续播不变。

## 验证

- harness：check_single_writer、PassHarness、NoteCueHarness、
  NoteCueSliceHarness、SpeedControlHarness（更新）、SpeedHarness、
  PlanHarness、CompletionHarness、BookCountHarness、ChapterEditHarness、
  新 V1370Harness（MarkRange / stepAll / LastPosition 编解码）、其余仓内
  现成套件能跑尽跑。
- build-manual.sh 构建，aapt badging 验 61/1.37.0，记 size/md5。
- CHANGELOG [1.37.0] + WhatsNew 条目（含试用路径与为什么）。
- 分件提交（只按文件名 add）；不 push、不打 tag、不发版，等主助理复核。

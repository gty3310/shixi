# v1.38.0 任务清单（2026-12-03 用户定稿开工：三书首页主卡统一）

现行 v1.37.1 / vc62 → 本版 vc63 / 1.38.0。红线：遍数单一事实源（手动改数只走
PassCounter 入口）、系统性修复禁止补丁止血（AGENTS.md）。

## 需求（用户已定稿）

首页三书主卡统一为《论语》式可展开组头卡：组头＝书名＋全书 X 节、今日步进器
（常显、裸字符 −/＋、无圈无框）、整本统计行、本月进度、阅读＋播放钮、展开/收起；
展开逐节成行（节名、今日步进器、该节统计行、阅读/播放钮）。大学（12 节）、
中庸（24 小节）原单曲卡（含中庸带圈步进器）退场；其他非分组单曲书不动。

## 现状摸底（动手前已逐件查实）

1. 《论语》是真分组：20 轨各带 group="论语"，组头走 buildGroupHeader 的分章账
   分支（hdrChaptered），篇行走 buildPianRow（参数为篇轨 Track）。
2. 大学/中庸各只有一轨（group==null），走 bindCard 单曲卡：带圈步进器＝
   todayRow 点开才展开的 btnMinus/btnPlus（item_track.xml），统计读 records 老账；
   分章数据在 ContentRepo.Book.chapters（大学 12 节/中庸 24 节，章题如「第一節」）
   与 chapter_stats（篇目页 ChapterListActivity 在用），首页未用。
3. 整本统计派生已有唯一出处：ChapterStatLine（窗口派生/标签/拼串）＋
   MainActivity.orderedCardStatKeys（勾选唯一读取口）＋BookCountFormat.wholeBook
   （整本折算）；组头与篇目页整本行已在用，本版直接复用、不许第二套。
4. 章级播放/阅读的既有路径在 ChapterListActivity：播＝ACTION_PLAY_CHAPTER
   （整轨＋章起止×ContentRepo.scaleFor），读＝ReaderActivity＋
   EXTRA_SCROLL_SENT_ID 落章首句；整本播放＝本书任一轨在播则 TOGGLE、否则
   以全书起止范围 playChapter(0,…)。PlayerService 无公开的当前章序号，
   章行「正在播」判定只能用 currentPosition() 落在该章范围内推断。
5. PlanBooks 口径：daxue unitName=节/12 章，zhongyong unitName=节/24 章；
   用户定稿口径中庸称「小节」——本版首页主卡内（计数/本月进度/提示行/节行题）
   中庸统一用「小节」，篇目页等既有页面仍用「节」（PlanBooks 不动，避免计划页
   连带变更），此差异在交付报告中明示。
6. 拖拽：单曲卡以 tag=轨 id 注册 cardViews、unitOfView 按轨 id 回 [i,i+1)；
   rebuildChildOrder 对 group==null 只加 cardViews 一件——书行视图须另设
   bookRowViews 并在此补挂，否则重排后节行丢失。

## 实现计划（全部落 MainActivity，除注明外）

1. 识别：新增 chapteredSingleBook(Track)——group==null 前提下，bookIdOfTrackFull
   对得上 PlanBooks（chapterCount>1）、该书在列表中恰一轨、homeBook(bookId)
   （ContentRepo.load＋已选 AI 声音时 loadVoice，与篇目页同口径）的章数与
   PlanBooks 一致，四条全合才算「单轨分章书」。大学/中庸命中；其余单曲书
   （含无内容包、章数不符者）维持 bindCard 原样。
2. 组头：新增 buildBookHeader——与 buildGroupHeader 分章账分支同式（朱砂竖条＋
   米色底、第一行书名＋「全X节/小节」＋「章列表 ›」入口、右上角整本步进器、
   统计行、本月进度、阅读/播放钮、右端展开三角）。统计行拼串逐字复用组头
   既有写法（ChapterStatLine.Counts 整本适配＋cardStatKeys＋wholeBook）；
   整本步进走 PassCounter.manualStepWholeBook；播放走 playWholeBook（镜像
   篇目页 playWhole 的非论语分支）；整卡点击切换展开（expandedBooks 持久化
   ui_prefs/expandedBooks），长按按轨拖动（tag=轨 id）。
3. 节行：新增 buildBookChapterRow——与 buildPianRow 同式（今日小标、今日步进器
   走 manualAdjustChapterToday、点数字开 showChapterTodayEditor、统计行＝
   章时长＋chapterCardStatText、圆形播放钮、金色阅读钮）。与篇行的不得已差异：
   播放播的是整轨内的本节范围（ACTION_PLAY_CHAPTER）、阅读落本节首句、
   时长为本节音频范围时长、「正在播」按播放位置落章范围判定、节题用内容包
   章题（「第一節」）而非篇目页的「第 N 节 · 章题」拼接（避免同义重复）。
4. 展开/收起：展开态全节成行；收起态只露今日有遍数的节＋提示行（buildHintRow
   参数化单位词，buildGroupHintRow 改为以「篇」委托，行为不变）。
5. 拖拽整合：header 注册 cardViews（tag=轨 id），节行注册 bookRowViews（键为
   轨 id、行 tag 同为轨 id），rebuildChildOrder 在单曲分支补挂书行。
6. 退场：大学/中庸不再走 bindCard（带圈步进器、records 统计、卡上「章」钮、
   删除/设置钮随单曲卡一并退场——与论语组头一致，本就无删除/设置入口；
   整本删书走书库入口不变）。bindCard 本体不改，非分章单曲书行为不变。
7. 版本与文档：build-manual.sh 版本 1.38.0 / vc63；CHANGELOG [1.38.0]；
   WhatsNew 新条目（用户语言，含真机未验如实标注）。

## 测试计划

- 新 harness tools/bookcard_harness/BookCardHarness：驱动 ChapterStatLine＋
  BookCountFormat 本体，合成大学 12 节/中庸 24 节分章账逐日数据，断言：
  整本今日＝wholeBook(Σ各节今日, 节数) 且 Σ 口径与逐节直算一致；整本各时段
  派生与「逐节派生再求和」同值；节行统计（chapterCardStatText 同路）与篇目页
  篇行同源同值；勾选只显勾选项（整本行与节行各验一遍）。
- 全量回归：既有 harness 逐套跑（chapterstat 38、pass 33、notecue 49、
  notecueslice 108、speedcontrol 34、speed 14、plan 43、completion 13、
  bookcount 11、chapteredit 36、notes 6、handle 8、update 62、v1370 24、
  reader_note 20）＋check_single_writer.sh 绿灯。
- 构建：bash build-manual.sh 全量，报 APK size/md5/sha256 与 aapt badging。

## 验收口径（真机，未验先行如实标注）

本机无 KVM、模拟器起不来，本版只做到代码＋桌面 harness 级。真机验收：
大学/中庸主卡与论语同式（步进器无圈、点整本 ± 各节齐动、统计与篇目页逐节
对数、展开逐节成行且节行播放/阅读落点正确、中庸单位词为小节）。

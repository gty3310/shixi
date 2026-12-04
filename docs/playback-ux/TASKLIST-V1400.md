# v1.40.0 任务清单：播完末句记遍数（设计三）＋冷启动必恢复（设计二）

- 依据：docs/playback-ux/DESIGN.md 第二、三节（用户 2026-12-04 已审定）；AGENTS.md 红线一/二。
- 范围：只做到提交级，不 push、不打 tag、不发版。版本号 1.40.0 / versionCode 65。

## 现状核查结论（2026-12-04，探针 harness 实测＋代码核查）

### 第三项（PassMonitor 完成判定）
探针：单章轨（论语式，251s）、多章轨（大学式，3×60s）直驱现行 PassMonitor。

已满足新口径的：
- S1/S2/S7 中途起播（单章轨章中、多章轨章中、多章轨末章章中）播到章尾 → 记一遍 ✓
- S3 末句带注：念注进行中不记，注播完、主轨越过章尾才记 ✓（与「注播完才算章完」一致）
- S3b/S3c 念注中暂停切走 / 进程被杀 → onLeave / 快照 chapterDue 补记 ✓
- S4 从末句句首起播（末句 6s）→ 记 ✓；章末三种去向（跳章/停留/暂停）不影响判定
  （代码核查：commitPass 一律在 gateAdvance 押后去向之前执行）✓

缺口（根因同一：现行「章身/章尾」分界是固定时间尾线＝章长 1/10、钳 500–2000ms，
与用户口径的单位「最后一句」不是一回事，末句常长于 2s）：
- G1 重记：一章已记后，把进度拖回末句句身（末句 6s、拖到距尾 3s 处，落在尾线之外）
  重播末句 → 再记一遍（探针 S6：chapters=2）。设计明令：章末回拖重播末句不得重复记。
- G2 口径不齐：从末句句身中段起播（距尾 3s、只听末句后半段）现行会记；
  按新口径「必须实际播放经过（播完整）最后一句」不应记。

跟读口径（现状明示，本版不变更）：跟读位置同样喂 PassMonitor、收尾走 onTrackEnded，
与普通播完同一判定同一入口；新门对跟读同样生效（跟读逐句播，天然整句播完，不受影响）。
识读：chapterSuspended 时只记曲目不记章（trackOnlyEnd），不变。

### 第二项（冷启动恢复）
状态清单与落盘时机：
- 书/篇/句：LastPosition（prefs last_position）——阅读页句变化/退出时写全量；
  服务仅在暂停/切曲/stopAll/onDestroy 经 saveCurrentPosition 写 trackId+posMs。
- 进度：tracks.json 的 per-track positionMs（待播定位真源）——落盘时机同上；
  **播放中无周期 checkpoint**：进程被杀/重启且没走过暂停/销毁时，位置回退到上次落盘点。
- 倍速：settings.json 改速即写 ✓；听法/循环/跟读开关：各自 prefs、服务 onCreate 恢复 ✓。
恢复入口缺口：
- R1 播放器无恢复：服务冷启 current==null，播放条显示「未在播放 0:00/0:00」，
  没有任何入口把上次曲目装回待播——用户「打开不是上次位置」的主因。
- R2 句与进度可能不一致：flat（句）只由阅读页维护；在家听不打开阅读页时 posMs 前进、
  flat 停在旧值，冷启进阅读页按 flat 跳到旧句。
- R3 失效静默：LastPosition 指向的曲目已删时，首页恢复静默无提示。

## 施工清单

### 第三项：末句门（判定只改 PassMonitor，写入仍只走 PassCounter）
- [x] PassMonitor 新增每章「末句起点」表（最后一句有声句起点，未知=-1）：
      loadTrack 加带末句表的新重载，旧签名委托（无数据时回落现行尾线口径）。
- [x] 新增 attempt 级状态 lastSentencePlayed：连续播放的位置曾到达末句起点或其之前
      （含以 seek/装载落在末句起点或其之前、随后顺播越过该点）即置真；
      seek 落进末句句身（起点之后）则清零；换章/新 attempt/回绕时复位。
- [x] 完成门统一：onSample 越尾、onTrackEnded、onLeave 三处出章事件与
      Snapshot.chapterDue() 都要求 armed && lastSentencePlayed（无末句数据时只看 armed，
      与现行一致）；曲目事件不加此门（现行口径：拖到结尾曲目仍记，章不记）。
- [x] Snapshot 新增 lsPlayed/lsKnown 两字段；PassCounter pass_session.json 读写同步
      （optBoolean 缺省：lsKnown 缺省 false＝旧快照按旧口径补记，升级不丢账）。
- [x] PlayerService.setupChapterMonitor 建章界表时一并算每章末句起点
      （同一遍内容数据遍历：最后一句 !noAudio && startMs>=0 的句，×scale），
      attachPassMonitor 传入 PassMonitor。不新增任何存储。
- [x] 记账后刷新沿既有 commitPass→onCountChanged 路径，不动。

### 第二项：冷启动恢复（系统性补强，不新增第二套状态）
- [x] 周期 checkpoint：chapterStep 既有 250ms 拍内加节流——距上次落盘 ≥5s 且
      位置变化 >1s 时，走既有 saveCurrentPosition() 唯一写路径落盘
      （tracks.json + LastPosition.touchTrack 同步前进）；节流判定抽纯逻辑类
      PositionCheckpoint（无 Android 依赖，桌面可测）。
- [x] 服务冷启同一恢复入口：PlayerService.onCreate 末尾 restoreLastTrackOnColdStart()——
      current==null 且 LastPosition 指向仍存在的曲目时 restoreLoad() 装载待播：
      复用 holdAfterPrepare（新增 holdNextPrepare 传递位，playTrack 默认行为不变），
      停在 positionMs、不出声；需选声的书跳过（不弹窗打扰）；曲目已删不装载。
- [x] 阅读页恢复定位改进度优先：lp.posMs 经既有 buildTimeline/findTimedIndex 推当前句，
      与 lp.flat 不一致时以 posMs 推得为准；lp.flat 仅作 posMs 缺失/无时间轴时的兜底。
- [x] 首页失效明示：冷启（savedInstanceState==null）时 LastPosition 指向的曲目已不存在
      → 一次性 Toast 提示已回到首页，不再静默。

### 测试与版本
- [x] 新增 tools/pass_end_harness/PassEndHarness：中途起播记、末句念注尾巴（注中不记/
      注后记）、回拖末句防重复（G1）、拖到末句句身中段起播不记（G2）、末句句首起播记、
      无末句数据回落旧口径、快照补记带新门、旧快照（无 ls 字段语义）仍可补记。
- [x] 新增 tools/resume_harness/ResumeHarness：PositionCheckpoint 节流判定 +
      LastPosition.Data 编解码往返与坏串兜底。
- [x] 既有 PassHarness 等全量回归绿灯（ChapterEdit 34/36 既有日期敏感失败除外，注明）。
- [x] tools/check_single_writer.sh 绿灯（本版不应新增任何账本写入点）。
- [x] 版本号 1.40.0 / versionCode 65（build-manual.sh）；CHANGELOG [1.40.0]、
      WhatsNew 按仓规矩（含真机未验标注与验收清单）。
- [x] 构建 bash build-manual.sh 通过，报 APK size/md5/sha256 与 aapt 版本号。

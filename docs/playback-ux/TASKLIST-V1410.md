# v1.41.0 Task List：整本总时长随倍速实时可见

- 依据：docs/playback-ux/DESIGN.md 第一节（用户 2026-12-04 已审定；显示位按设计稿建议口径两处都放）。
- 范围：只做设计稿第一项。归一化只留系数来源一处接口，不实现。
- 基线：本地 main a81d02d（v1.40.0）之上叠加；只做到提交级，不 push、不打 tag、不发版。

## 现状核查结论（动手前已核）
- 单轨/单节/单章时长已按倍速渲染：MainActivity 卡片与节行走 `Store.fmtDurationAt(durationMs, store.speed)`，改速后经既有路径重渲（v1.12.0 口径）；篇目页每章另有「约 X 分钟」（原始时长口径，本版不动）。
- 缺口属实：首页组头/书头与篇目页顶部整本行都只有遍数统计，无整本总时长。

## 任务
- [x] 1. 新增纯逻辑类 `BookDurationLine`（与 ChapterStatLine 同风格、无 Android 依赖）：
  - `totalMs(long[] chapterMs)`：整本总时长聚合＝Σ各章/节时长；零/负时长（缺音频章）按 0 兜底、不中断求和；空数组/全缺 → 0。
  - `text(long[] chapterMs, float speed)`：整本时长显示串——聚合后经唯一换算口径（Store.scaledMs/fmtDuration 同一实现）按倍速换算并拼「全书约 X」；总时长为 0 时返回空串（调用方不显示，不占位）。
  - 换算实现只此一份：若 Store 的 fmtDurationAt 无法被桌面 harness 直接驱动，则把纯换算/格式化实现下沉到本类、Store 改为转调本类，保持全仓只有一套换算口径（调用点签名不变）。
- [x] 2. 首页显示位（两类分章书头都加，统计行同行追加「全书约 X」一项，分隔符与既有拼法一致）：
  - `buildGroupHeader`（论语组头）：各篇时长＝各篇 Track.durationMs，聚合后拼入整本统计行末尾。
  - `buildBookHeader`（大学/中庸单轨分章书头）：各节时长＝节行同源的 chapterRange×scale 口径（与节行 chDurMs 逐节同值），聚合后拼入整本统计行末尾。
  - 普通单曲书不加（整本时长即该轨时长、卡上已有，不重复加位）；无分章账的普通组头不加（非三本分章书口径外）。
- [x] 3. 篇目页显示位：`ChapterListActivity` 顶部整本统计行（chWholeStats）末尾追加「全书约 X」一项；各章时长与本页章行同源（单轨书＝句时间轴范围×scale；论语＝各篇 Track.durationMs）。book==null 时不显示。
- [x] 4. 改速即变：两处整本时长都只出现在既有重渲路径构建的视图里（首页 buildTrackList/refreshAll、篇目页 buildList），倍速变化走既有重渲即自动更新，不新起刷新机制、不加监听器。代码注释标明此点。
- [x] 5. 归一化接口：聚合与换算之间只经 `Store.fmtDurationAt(Σ, speed)` 一个入口（或其下沉后的等价唯一入口），注释标明「归一化上线后仅换此处 speed 的来源（用户倍速×归一化系数），显示层不动」。
- [x] 6. Harness：新增 `tools/bookduration_harness/BookDurationHarness.java`，覆盖：
  - 多章求和（含逐章值手算对值）；
  - 倍速换算（1.0 原样、2.0 约减半、0.5 加倍，与 Store.fmtDurationAt 逐字一致——直接驱动同一实现）；
  - 零时长/缺时长章兜底（混入 0/负值不影响其余章求和；全缺 → 空串不显示）；
  - 空数组兜底。
  输出存 harness_output_v1410.txt。
- [x] 7. 全量回归：既有 harness 全跑一遍绿灯（ChapterEdit 34/36 既有日期敏感失败除外、注明）；tools/check_single_writer.sh 绿灯（本版不触记账，应无变化）。
- [x] 8. 版本与文档：版本号 1.41.0 / versionCode 66（build-manual.sh 或 gradle 配置按仓内既有落点）；CHANGELOG [1.41.0] 条目＋WhatsNew 文案（真机未验如实标注；验收清单：论语开 2 倍速整本时长约减半、改速即变、三本书卡与篇目页两处口径一致）。
- [x] 9. 构建校验：build-manual.sh 构建通过，报 APK size/md5/sha256 与 aapt badging 版本号。
- [x] 10. 提交：git add 只按文件名逐个 add 本版文件；不碰 macos/ci、.github、docs 下他人未跟踪文件。

## 不做（本版外）
- 语速归一化本体（基准 200 字/分）——待排，只留接口。
- 篇目页每章「约 X 分钟」的口径变更（维持原始时长口径）。
- 普通单曲书/普通组头新增整本时长位。

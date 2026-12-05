# 播放位置口径修正 · task list（2026-12-05 用户亲定，并入 v1.40.0 层）

## 口径

只记**全局一个**「上次关掉软件时停在哪」的位置（LastPosition），冷启/重启后
恢复到该处。**不记每一章各自的位置**：任何一章，除冷启恢复落点外，点开
（篇目页点播、整本播放、首页点播）或连播进入（章末自动进下一章/下一曲）
一律从第一句（曲首）开始。

## 病灶定位（每章位置的写入/读取点）

- 写：`Store.saveTracks` 把每曲 `positionMs` 写进 tracks.json（每曲一份＝
  多曲书的每章一份）；`Store.loadTracks` 读回。
- 读（起播）：`PlayerService.onPrepared` 普通装载分支以 `current.positionMs`
  起播——首页点播、整本播放（篇目页 lunyu 走 ACTION_PLAY_TRACK）、连播进
  下一曲、skip 切曲全部中招：走到哪一章都从那章上次停点播起。
- 读（展示）：`MainActivity.updateCardProgress` 以 `t.positionMs` 画每卡
  进度条＋「上次听到」。
- 读（对账）：`onPrepared` 切声分支按存量 `positionMs` 做跨时间轴映射——
  改后只对冷启恢复的存量有意义，保留但只喂恢复位置。

## 做法（系统性摘除，不堵单点）

- [x] 新增纯逻辑 `LoadStartPolicy`：装载起播位置的唯一裁决——显式指定
      （点句/章级/切声的 pendingSeek）＞冷启恢复存量＞0；显式与恢复两路
      沿用既有钳制（显式留尾 500ms、恢复近结尾回落 0）。
- [x] `PlayerService.onPrepared` 改走 LoadStartPolicy；新增一次性标记
      `resumeSavedOnLoad`＋曲目 id 守卫，仅 `restoreLoad` 置位、装载时消费。
- [x] `restoreLoad(t, posMs)`：恢复位置由 LastPosition 显式传入并预置
      `t.positionMs`（切声对账映射同一份存量）；`playTrack` 入口的
      touchTrack 改记本次装载的实际起点，不再把目标曲目的旧存量写进
      全局记录。
- [x] `Store`：tracks.json 不再写/读 `pos`（存量文件里的 pos 自此忽略，
      每章记忆一次性作废）；`Track.positionMs` 降为运行时镜像（当前
      装载曲目的实时位置），类注释同步。
- [x] `MainActivity.updateCardProgress`：进度/「上次听到」只认全局一份——
      正在装载的曲目用其实时镜像、全局上次曲目用 LastPosition.posMs、
      其余 0 且不显示「上次听到」。
- [x] `LastPosition` 类头注释同步新口径（删 per-track 真源旧述）。
- [x] harness：ResumeHarness 扩 LoadStartPolicy 三路径（①曾听一半的章
      从篇目页点开→章首；②连播自动进下一章→章首；③冷启恢复→全局
      最后位置）＋两路钳制守卫。
- [x] 跑 `tools/check_single_writer.sh` 与全量回归（ChapterEdit 34/36
      两条日期敏感失败为既有问题）。
- [x] 本 VM 无 KVM、模拟器起不来：只到 harness 层，真机/模拟器未验，
      报告如实标注。

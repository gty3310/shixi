# TASKLIST — v1.45.0 本地 TTS（Kokoro）＋建议角标补做

- 日期：2026-12-06　状态：开发完成待审（本地提交，未 push、未打 tag、未发版、未部署函数）
- 选型已定（用户 2026-12-06 拍板）：Kokoro int8（sherpa-onnx kokoro-int8-multi-lang-v1_1，Apache-2.0，单模型中英混读）；分发走 App 内下载（复用 AsrModelStore 的 Gitee 分片通道），模型不进 APK
- 路线图顺延：本版插入后 v1.46 阅读器 → v1.47 笔记搜句 → v1.48 打卡 → v1.49 设置 → v1.50 答疑（ROADMAP-V2.md 顺延注记二）

## 范围一：TTS 引擎与分发

- [x] 模型包准备：官方 tar.bz2 按现行包布局拆十件（kokoro/ 目录、2MiB 分片、逐片 md5＋整件 size/md5），清单 model-manifest.json 并入 kokoro 段；校验值内置进 TtsModelStore.FILES
- [x] 上传 shixi-models：仿 ASR 上传脚本（动态代理凭据、私有仓校验、按远程 size 幂等、manifest 最后合入、App 只读令牌 spot verify）
- [x] TtsModelStore：下载/续传/双重校验/删除/状态（DlState 订阅与 AsrModelStore 同形态）；zip 两件解压＋标记校验＋删 zip；音色偏好存 reader_prefs
- [x] 纯逻辑抽取：TtsModelPlans（计划构建）、KokoroConfigPlan（路径组装与就绪口径）、KokoroVoices（官方 sid 表）、TtsSentenceChunker（分句）
- [x] KokoroEngine 单例＋KokoroSpeaker（ReplySpeaker 实现：按句流式合成、AudioTrack 边合成边播、stop 中止、失败明示不假装）
- [x] AiChatPanel 接线：模型就绪走 Kokoro、未就绪回退系统 TTS＋本场首次明示；hide 时两边都 stop
- [x] 设置「本地语音」：状态行＋TtsModelUi（下载对话框状态机／管理面／音色选择＋试听／删除二次确认）；普通设置行不出现模型真名
- [x] 纯 JVM 自检：tools/tts_harness/TtsHarness（配置组装与文件口径层）；真机发声列未验

## 范围二：建议角标补做

- [x] 布局：两宿主页 aiOverlay 加 fabAiBadge（朱砂圆＋白边、内标条数）
- [x] SuggestBadgePolicy 纯逻辑显隐＋harness 六态矩阵
- [x] AiChatPanel：bindFab 程序化定位角标（随 FAB 布局变化贴钮角右上）；refreshFab 时缓存过期顺带本地重算（computeLocalCache 与 refreshSuggestions 共用，不联网）；show() 记已看清角标；AiSuggestStore 存角标已看日期（随清空一并清）

## 验证与文档

- [x] TtsHarness 65/65；全量回归绿（ChapterEdit 34/36 为既有日期敏感失败，pristine 同值）
- [x] check_single_writer.sh 绿灯；build-manual.sh 通过；aapt badging 70 / 1.45.0
- [x] ROADMAP-V2.md 顺延＋交叉引用；DESIGN.md 角标注记补做回填；CHANGELOG [1.45.0] 未发布条目；WhatsNew 1.45.0 条目
- [ ] 未验：真机发声与音色听感、下载全程真机实测、角标视觉（待发版前真机走查）

## 与任务书不一致（如实）

1. 实际下载量 190,611,733 B（约 190.6MB）≠ 约 140MB：140MB 是上游 tar.bz2 的 bzip2 压缩量；分片通道按原文件计、espeak 数据未裁。文案按实数。
2. lexicon-gb-en.txt 未打包：配置只加载 us-en＋zh。
3. 父级调研脚本 zm_060(sid85) 与官方 sid 表不符：按官方表 zm_061。

# 更新日志

本项目按 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/) 维护，
版本号遵循语义化版本。每版条目记发布提交短 hash 与对比链接。

## [Unreleased]

写笔记与选句界面改版（用户 2026-12-30 看原型后同意）。**未经真机验收。**
- 写笔记改为单独整页：顶栏「取消／写笔记／保存」，原句＋「看注释」，整片输入区，底部工具条「标签 · 谁能看到 · 播放」；标签与可见范围各开一张底部面板，不再横滑、不再截字
- 在解读页里写笔记仍上下分屏，下半屏换成同一套编辑区
- 有没保存的改动时，取消／返回先确认（此前顶栏「完成」「✕」与返回键会直接丢字）
- 选句界面：浅色顶栏（✕、句数、播放），去掉「完成」与提示行；三色改圆点，下排「写笔记／查询／⋯」
- 看笔记卡片换同一套样式
- 阅读页在前台时悬浮按钮与悬浮播放卡自动收起
- 横排拼音之间留空

「查询」与「问 AI」改版（用户 2026-12-30 看原型后同意）。**未经真机验收；云端改动未部署。**
- 查询面板：四个现成问法两个一排放在问题框上面；问题框和两个按钮换成同一套样式
- 结果页改名「网上找到的」：按问法分节，每一点底下一行出处和「摘入笔记」；是网上原话的用「」引出；底部直接接着问、写笔记；复制与改问题收进「⋯」
- 去掉「AI 概括」标注
- 写笔记页新增「问 AI」：上面查资料、接着问，下面接着写；返回键先收起研究
- 云端 `shixi-chat`：回答必须依据检索到的网页，每一点带出处，没有网页出处的点丢掉；整次查不到返回 `no_sources`（旧版 App 显示为查询失败，可点「查网页」）。请求与响应格式不变
- 旧版存下的解读缓存不再使用

## [1.52.0] - 2026-12-29
用户真机试 1.51.0 后反馈：AI 反复问同一句、不能把不连续的篇放进一个列表、列表只能 5 个。**未经真机验收。**
- 倍速上限 8→10；滑杆改为两根（0.5–3× 与 3–10×，端头「⋯」互换；换杆后本次拖动余下部分不计，避免直接跳到 10×）
- 列表改为存（书，篇）表：可跨书、不连续，按说的先后播；旧的起止篇数据原样读得出。上限 100，多张时默认收起
- 一句话可建多个列表（一张确认卡，各自的遍数与顺序），全建或全不建
- 根因一：云端只从最后一句话里找遍数，多轮对话里回「确定了」即被打回重问。现按本件事里最近一次说过的遍数认
- 根因二：多轮建列表中的话可能被当成记账。现在同一件事里没明说读过的，不许记账
- 提示词：说齐即出卡、不再用文字求确认；做不到要说原因，不原样重复上一问
- 新能力由请求的 `playlist_ranges` 开启，1.51.0 的请求形状不变

### 发布记录（2026-12-29）
- 构建自 main 提交 d857c0e，versionCode 82，签名指纹自检一致；size 43281423、sha256 `dbac61bf32b07f661c3995a167f6c3329a70153f627a8252d6b0b6ce5080e9dc`；dex 内钥匙与内置资源同 v1.51.0
- 云端 `shixi-chat` 已部署，publishable key 实测：多轮改口后「确定了」直接出卡、一次两个列表、跨书列表、旧版请求形状、记账语句均通过
- 安装包直接交给用户；GitHub Release、Drive、Gitee 均未发布（原因同 1.51.0）

## [1.51.0] - 2026-12-29

本版含下列播放列表功能，以及此前合入 main、尚未发版的高倍速播放修复。打包与发版：Claude Code（用户 2026-12-29 批准）。**未经真机验收。**

### 发布记录（2026-12-29）
- 构建自 main 提交 c9ffd83，`bash build-manual.sh` 全量通过（签名指纹自检一致）；versionCode 81；包 size 43277327、md5 `4a75119e18990332af29e293f26d3394`、sha256 `6b068028e524ca2339cd6a340aac04daf331c818f82c16bed2f2a3ec7ca558aa`；dex 内钥匙与 v1.50.1 发布包一致
- 云端 `shixi-chat` 已部署（含安排性语句的确定性校验，晚于构建提交，只改云端），用 publishable key 冒烟通过
- 安装包已直接交给用户。**四个对外渠道均未落地**：GitHub Release 与版本标签被本会话类型禁止（403）；Drive 连接器单文件上限约 7 MB；Gitee 发行仓附件配额 1 GB 已满（此前几版传不上去的原因）。App 内更新暂时看不到本版

### 新增（播放列表）

需求：用户 2026-12-08 提出（聊天里说读哪几篇、读几遍，建成列表连着播）。Muse 起的头未推到 GitHub，由 Claude Code 从现行 main 重写。

- 聊天里说「读《论语》第一到第五篇，每篇三遍」→ 出确认卡，点「确认创建」才建；顺序可选「逐篇连读」或「整轮循环」
- 首页书目上方出列表卡：逐篇一行、各有播放钮，点哪篇从哪篇起按序往下播；进度「已读/目标」，全读完卡顶标「已读完」；可折叠、可删除（只删列表，遍数不动）；最多 5 个，自动起名
- 进度不另记账：建列表时抄下各篇累计遍数作底数，进度＝现在的累计 − 底数。手动增减、列表外读的遍数都算
- 列表播放时跟读自动关闭；单点别处、上一首／下一首即退出列表播放
- 云端 `shixi-chat` 新增动作 `make_playlist`，只对请求声明 `features:["playlist"]` 的 App 开放，旧版行为不变；遍数必须出自原话

需求：用户 2026-12-28 实报——倍速开到 7、8 倍就播不出，或者播完不会自动接着播，并要求直接改好提 PR。本节在 v1.50.1（同一问题的先行修复）之上，补它没盖住的几处，并把起播与出错恢复收成可桌面测试的纯逻辑。

### 修复
- **退过档之后，再选什么速度都不生效**（v1.50.1 引入）：出错自动恢复时记下的退档速度没有清除，之后用户改选 1 倍，仍按退到的那一档放，要重开 App 才好。现在上限只对「系统不收」的档位起作用，用户重新选速度、或换了出声设备（耳机、蓝牙）就忘掉重试
- **每一篇开头仍可能先断一下**：v1.50.1 是 `start()` 之后立刻提速，而声音通道要过几十毫秒才真正打开，高倍速仍可能被带进开通道那一步、播放器报错，靠重装退一档再来；收得下的速度越低，重装次数越多。改为先静音按 1 倍开播，看到位置在走（通道已开）再提速、回到起点出声；这时被拒只是「没改成」，逐档退到能播为止，不用重装，下一篇也不再从头撞起。2 倍以内照旧直接开播，不多等
- **暂停中播放器出错会自己响起来**：自动恢复只在「正在播」时做；暂停中出错只存好位置，等用户点播放再接
- **出错后快速暂停再播，会从头放**：出过错的曲目一律从停下的地方重新装载
- **开了播却一直没声音、也不报错**：开播 4 秒位置都不走，按出错处理；30 秒内最多自动重试三次（低一档、2 倍以内、1 倍），仍不行就停下并说明，不假装在播
- **末章单章循环跑回整本开头**：末章之后剩的音频不够一次采样时（《大学》原声 2 倍起就可能，8 倍六次里约五次），会从整本第一章放起。现在回末章章首
- **最后一篇播完停住后再点播放，听完不记遍**：播完状态下原地重播没有新开一遍。现在按新的一遍重新装载
- 单章循环的「播完」回声：由新的纯逻辑类 `BoundaryEcho` 按「新的一遍有没有真的放起来」判断，不看时间、也不看播放器自报的状态

### 变更
- 起播、定速、出错恢复的编排收进纯逻辑类 `PlaybackStarter`，正文与念注两只播放器共用；`PlayerService` 里只剩 `startMain()` 一个起播入口、`resetPlayer()` 一处重装、`onMainPlayerDead()` 一处出错处理
- 退档时，播放条速度与时间、调速板、跟读停顿、通知都按实际在放的速度走；调速板写明「8.0×（手机放不了，现在是 6.0×）」。用户选的倍速不改
- 跟读容差与提前量公式收进 `FollowTiming`；`SpeedFallback` 的两项职责（退档阶梯、跟读容差）分别由 `PlaybackStarter`／`SpeedControl.stepTarget` 与 `FollowTiming` 承担，该类与它的 harness 删除，避免两套并存
- 本地朗读：出声门槛 50 毫秒（安卓 12+），更早的系统在句尾补静音推起来；5 秒播放头不动报错停下，不再当作「已读完」往下跳（会误记遍数）
- 诊断流水：`PLAY_SPEED`（每次装载落定在几倍）、`SPEED_REJECT`（哪一档被拒）、`SPEED_DOWN`、`MP_ERROR`、`TRACK_END echo=…`，带出声设备类别（外放／蓝牙／有线，不记设备名）

### 验收
- 新增 `PlaybackHarness` 60/60：起播退档、出错恢复、回声判定、跟读容差，含 3000 轮随机「任意上限×任意操作」，没有一轮是「没声音却显示在播」；七处故意改坏都能被测出来
- 全量编译通过；能在本机跑的回归 harness 与改动前逐项一致（`ChapterEditHarness` 的 2 条失败改动前就有；`PassIntegrationHarness`、`NoteCueSliceHarness`、`TtsHarness`、`ModelPlanHarness` 缺本机没有的数据文件，未跑）；`check_single_writer` 绿灯，记账入口与去重键未动
- 未验：真机、念注播放器实际出声。没有在任何手机上看到过「倍速被拒」那行日志，根因来自代码、官方文档与别的机型的公开日志

## [1.50.1] - 2026-12-28

修复版：高倍速（7、8 倍）播不出、播完不接着播（Guild #20，Claude Duet 分析报告在 agent-guild 仓 docs/shixi/high-speed-playback-2026-12-28）。系统性修法：起播收成一个入口、出错自恢复、倍速相关阈值跟着倍速走。不动遍数记账（遍数仍只经 PassMonitor／PassCounter，去重键未动），`tools/check_single_writer.sh` 绿灯。

### 修复
- 起播唯一入口 `startPlayer`：先以 1 倍 `start()` 开声音通道、再设目标倍速并读回核对；被拒绝（异常或读回不符）就按刻度阶梯退档（8→7→6→5…）退到能播为止，界面 Toast 明示「当前输出最高只能到 X×」；用户选的倍速照存不改。六处起播（onPrepared、playTrack 同曲、playTrackAt、resume、跟读 advance、念注后恢复）与念注播放器全部改走「先开播再设速」
- 出错自恢复：`onError` 记 `MP_ERROR what/extra/speed/pos` 进 PassDiagLog、保住出错前位置（不再被写成 0）、自动重装同曲回原位并低一档重试一次，仍失败才停并提示；起播/拒绝/播完处理结果（PLAY_START／SPEED_REJECT／COMPLETE handled=）一并进诊断流水
- 单章循环回绕：去掉 1200ms 回声时间窗，改看播放器真态——还在播＝回声忽略，真停了＝替它起播续下一遍（不重复记账）
- 跟读容差跟着倍速走：`SpeedFallback.followToleranceMs`＝max(300, 50×倍速＋150)，7、8 倍不再把正常推进误判成外部 seek 滑过停顿段
- 导入文档本地朗读：AudioTrack 起播门槛降到 1 帧（安卓 12+），`drain` 加停滞补静音＋5 秒超时兜底，短句不再永远不出声
- 暂停时拖倍速杆只记参数、不碰播放器，不会再自己响起来（播放中拖动照旧实时生效）

### 未做（报告建议的下一版候选）
- 自行解码＋大缓冲让 8 倍在不支持的设备上真能响：等本版诊断日志坐实「缓冲不够」再动手

### 验收
- 桌面：新增 `SpeedFallbackHarness` 23/23（退档阶梯＋跟读容差）；既有 harness 抽查不回退（见发布记录回填）
- 未验（如实）：本机无 KVM、模拟器起不来，未做模拟器／真机验证。真机待验：5、6、7、8 倍外放与蓝牙各一遍，原声／AI 声、循环开关、单章／整书、息屏连播（报告第 8 节清单）

### 发布记录（2026-12-28）
- 提交 475315c 已推 main、tag v1.50.1；构建 `bash build-manual.sh` 全量通过（签名指纹自检一致），aapt badging 实测 versionCode 80 / versionName 1.50.1；包 size 43265039、md5 `3e9f2b0712db997ae647f5d352829a54`、sha256 `0aa3dbc715a821159c00a5b154a2e5781d5cbadb095271b93e78ce18370c9ea6`
- 回归抽查：`SpeedFallbackHarness` 23/23、`SpeedControlHarness` 59/59、`tools/check_single_writer.sh` 绿灯（PassIntegrationHarness 需 org.json 桌面依赖、本机缺 jar 未跑，与既往基线无关的纯播放改动）
- GitHub Release v1.50.1 已挂 APK＋update.json，匿名回读核对一致；Drive「_软件 / 时习 APP / 安装文件」已换为本版（弦歌-v1.50.1.apk，md5 回读一致），旧 v1.50.0 已移入回收站
- **Gitee 欠账（如实）**：v1.50.1 的 Gitee Release 与 APK 附件未传，并入既有定时补传欠账（v1.48.1–v1.50.0 四版同样未落地）；App 内更新走 update.json 的 GitHub 源不受影响
## [1.50.0] - 2026-12-26

需求：用户 2026-12-26 定版调速改版（UI 小样「时习调速板 UI 小样」逐项核过）：最高速提到 8×、滑杆不均匀——1/3 处 1×、中间 1.5×、2/3 处 2×；点「速度」一次同时弹出常用速度与调速板，不再先点「自定义」；随后追加：预设快捷按钮全去掉、只剩一把杆、刻度印在杆上方一溜、弱磁吸、刻度删 1.25 与 2.5、最高 8× 不要 10×。

### 变更
- `SpeedControl` 重写为分段对数映射（倍速口径单一出处不变）：范围 0.5–8.0×；锚点钉死 0%＝0.5、1/3＝1.0、1/2＝1.5、2/3＝2.0、100%＝8.0，段内对数插值（等距等比）；滑杆 300 格，刻度 `TICKS`＝{0.5, 0.75, 1, 1.5, 2, 3, 4, 5, 6, 7, 8} 一份三用（杆上标注、磁吸点、－/＋跳格点）；弱磁吸＝格位距刻度 ≤3 格（±1% 杆长）时吸到刻度；删除旧线性映射、0.05 量化网格与 `PRESETS` 预设表，`labelOf` 统一走 `format`
- `SpeedPanelView` 重写：一把杆版——当前值大字＋刻度标注行（自绘 `TickLabelsView`，按刻度格位印数字、首尾防出界、当前刻度亮起）＋滑杆＋－/＋（按刻度逐格跳、点下即定版）；删预设排、「自定义」钮、「回到上次自定义值」钮与 3 秒自动收起（收起归宿主显隐）；拖动 live、松手 commit 的双通道不变
- `Store.speedCustom` 标记改义：当前值不在刻度上＝true；`customSpeed` 仅作旧 settings.json 兼容保留
- `ReadAloudSource.clampSpeed` 改走 `SpeedControl.clamp`：朗读源不再自立 3× 上限，与播放源同一 0.5–8× 口径（系统性收口，避免两条线分叉）
- 旧存量兼容：此前 ≤5.0 的自定义速度值在新范围内原样生效，仅杆上位置按新映射挪位

### 验收
- `SpeedControlHarness` 重写并全绿（59/59）：锚点精确穿过与逆映射、段内等距等比、刻度格位表（1.0@100 格、1.5@150、2.0@200、3.0@约 76.4%）、单调性、磁吸窗口内外、刻度/自由值往返、跳格（跳过 1.25/2.5、端点停住）、旧值 5.0 兼容、显示格式
- `check_single_writer` 绿灯（不触遍数账）
- 真机待验：点「速度」一次整板弹出、刻度与滑杆实际对位、磁吸手感、拖动 live 改速与松手定版、阅读页同面板、朗读源 3× 以上实际听感

### 发布记录
- 定版提交 7e2ebe1，tag v1.50.0；包 size 43,260,943、md5 `22e922cb3aeac4de526c772061b92702`、sha256 `d0b3335107dcafce6cb413971912b7e543ce775c5a8fc8ad04780414743a532a`、vc79
- 发版门全过：aapt badging 79/1.50.0；dex 解包只检出 shixi publishable key 一把（前缀对得上）；签名指纹一致；用该 key 对生产 shixi-chat 双冒烟——记遍数回 ok:true＋record 提案，explain 回 ok:true＋sections（出处为 null、按「AI 概括」fail-closed）
- GitHub Release v1.50.0 已发布（APK＋update.json 资产回读一致）；Drive「安装文件」已换版（file id `10teMvjCRQ0mjU56wpn_F-oQUd2cFsPnp`，回读一致，旧版 v1.49.0 已删）
- Gitee：Release v1.50.0 已建（id 1518864）、update.json 已挂、latest 已指向 v1.50.0，APK 附件未落地（上行连接上限的老问题），已并入定时重试 shixi-gitee-apk-retry（四版版）

## [1.49.0] - 2026-12-14

需求：用户 2026-12-12 定版阅读页「选句模式」（原型「弦歌 · 选句模式 UI 实例」）——多选几句后标色、写笔记；修掉系统选字浮层与底部面板盖住正文、笔记只挂首句、拼音被选上三处问题。

### 变更
- 阅读页长按一句进入选句模式：顶栏换成「✕ 已选 N 句 · 完成」，底部换成操作条（三色标记、笔记、复制、分享，外加小播放钮）。选句模式里点句只改选区、不跳播放：点选区前后＝连到那一句，点末句＝往回缩一句。音频照常播放。点句＝从这句播放不变，但不再顺带弹面板
- 正文不再走系统选字：没有「复制／全选／分享／朗读」系统浮层盖字；拼音层选不上，复制、分享只取正文（按当前简繁）
- 一条笔记挂在选中的整段上：存在段首句，另记段尾句与整段原文；正文里整段虚线下划、段尾后一个「✎ 笔记」标记，点开看笔记（可编辑、删除）。复习页「我的笔记」与今日一句显示整段原文。旧笔记原样即单句笔记，不迁移
- 笔记存储分两个写口：`setMark` 只改标色、`setNote` 只改笔记与它的段，互不覆盖（原 `upsert` 同时写两者，给段首句换色会冲掉段）
- 选句栏、操作条、笔记卡片都占自己的位置；正文区变矮（含键盘弹出）时，当前播放句（跟随中）或选区末句滚回可见处。人已手动滑走时不抢位置
- 标色后不退出选句模式（用户 2026-12-14 定）：标完色留在原地，可接着对同一选区写笔记；点「完成」或 ✕ 才退出
- 修复：从笔记卡片进入编辑态写笔记时点句子会跳去播放——`Bridge.sentence()` 在桥入口补编辑态守卫（`editFirst ≥ 0` 时点句不动作），与选句模式守卫同置一处（用户 2026-12-14 批准随本版修）

### 验收
- 新增 `SelectHarness` 32/32（选区规则；多句笔记存取、标色与笔记互不覆盖、重载、旧格式兼容、删笔记清段）
- 阅读页实跑（Chromium 触屏模拟）：短按走点句、长按进选句且吞掉随后点按、长按中挪指不算、选区只染汉字不染拼音、正文不可选、笔记段与标记绘制及重渲染后重放、正文变矮后当前句回到可见处
- 回归：NotesHarness、DocHarness、ResumeHarness、DailyHarness、ReadAloudHarness、PassHarness、PassEndHarness、LoopModeHarness、DocBindHarness、PassIntegrationHarness、V1370Harness 全绿；`check_single_writer` 绿灯（不触遍数账）

### 查询一期（同一 PR #17 续做）

需求：用户 2026-12-12 定版原型「查询」版本 A 并批准两期方案：一期做查询、全屏解读、出处、摘入笔记、笔记标签、私存；朋友可见与公开先显示为「即将开放」，二期再做账号与云端。

#### 新增
- 选句操作条改为「三色 · 笔记 · 查询 · ⋯」，复制原文与分享收进「⋯」
- 查询面板：四个可多选的勾（字词解释、白话翻译、出处背景、历代怎么讲，上次的选择会记住），「还想问什么」输入框 3 行起、随内容长到 6 行；两个出口「查网页」「问 AI」
- 问 AI → 全屏解读页：原句在顶上，每个勾一节。每一点都标小出处：核实过的是红色「——名家」，点开看原文摘句与「看原文网页」；没核实上的灰字「（未核实）」；没有出处的标「AI 概括」。每节可「摘入笔记」；写笔记时下半屏是平铺的笔记区，上半屏解读照常可滑。「追问」接在同一页后面，不另开对话。结果按「书 + 选段 + 勾 + 问题」存在本机（最多 120 条），再查同一段不重新联网
- 查网页 → 半屏内嵌网页：按网络、SIM 卡、时区自动选百度或谷歌，可手动切换，也可「在浏览器打开」，还能把网页结果转问 AI 或直接写笔记
- 笔记标签：保存前可选预设标签（疑问、有待实践、心得、要背熟、存疑待查），也可「＋ 新标签」自建（最长 8 字）；复习页「我的笔记」显示 #标签
- 笔记可见范围三档：🔒 自己看 / 👥 朋友可见 / 🌐 公开，保存钮随之变成「保存 / 发布给朋友 / 公开发布」。一期只开「自己看」，另两档显示为「即将开放」
- 云端函数 `shixi-chat` 新增 `kind:"explain"` 通道，两步走：①检索——联网插件找候选网页，服务端自己抓页，用原文的繁、简两种字形（App 一并发来）截出相关段落，编号成「资料」；②作答——模型依据资料经严格工具调用分节交回，出处只能填资料编号，网址由服务端回填（模型没有写网址的口子，编不出假网址），引文在已抓的整页上核对（省略号节引逐段核、常见异体字归一、编号记错一位的自动改指），对上才标「已核实」；没有资料支撑的点不许点名注家书名。每人每天 30 次（`SHIXI_EXPLAIN_PER_DAY`）
  - 为什么两步走：只让模型「联网后自己写出处网址」的一版，实测（《论语·学而》首章）10 条出处全是编造的整齐网址、0 条核实，还出了「明代杨伯峻」这类错；两步走后同一句 15/17 条核实（程树德《论语集释》、皇侃、翟灝等原文），《中庸》首章 24/29、《大学》「亲民／新民」孔颖达、程子、朱熹原注均核实，单次 8–44 秒（App 读超时 90 秒，服务端总预算 80 秒）

#### 变更
- `NotesStore.setNote` 增加标签与可见范围两个参数（传 null / -1＝保持原值）；清空笔记同时清空标签与可见范围。标签词表＝预设 + 自建 + 笔记里用过的（派生，不另存计数）。旧笔记没有这两个字段，读作「无标签、自己看」

#### 验收
- 新增 `ExplainHarness` 48/48（请求构造、繁简两种字形、响应解析不合规即拒、出处核实规则、缓存键与 LRU、摘入格式、追问拼接、搜索引擎选择）；`SelectHarness` 扩到 48/48（含标签存取）；云端 `explain.test.ts` 19/19、`contract.test.ts` 28/28，`deno check index.ts` 通过
- 回归：NotesHarness、DocHarness、ResumeHarness、DailyHarness、ReadAloudHarness、PassHarness、PassEndHarness、LoopModeHarness、SpeedHarness、PlanHarness、UpdateHarness、V1370Harness 等全绿；`ChapterEditHarness` 有 1 条失败，改动前的 HEAD 上同样失败，与本次无关；`check_single_writer` 绿灯（不触遍数账）
- 云端：先部署到独立的测试函数 `shixi-chat-staging` 用真实请求调通（见上），再上线。2026-12-12 已上线：`shixi-chat` version 2（ACTIVE、verify_jwt=false，源码＝提交 0631a37）；上线前后同一组记遍数用例（6 句：单篇、整本、缺书缺篇反问、闲聊、摆书清单、篇名序数）＋建议通道逐项一致，线上解读实测 15 秒、6 条出处核实 5 条；测试函数已删
- 未做：真机界面实跑

### 发布记录（2026-12-14）
- 定版提交 67b16fd，tag v1.49.0；包体 43,260,943 字节，md5 `e07207bf0901c244533c02adf37bd5cb`，sha256 `eaef5f67d111658abbb58a937791d5120a700e2ccdaf99634e7120cf81be3bad`
- 发版门全过：解包验钥匙（dex 内只检出时习 publishable key 一把）、签名指纹与 WORKFLOW.md 记录一致、`check_single_writer` 绿灯；用 App 携带的 publishable key 对生产 `shixi-chat` 冒烟：记遍数通道回 record 提案（阳货第十七 delta+1）、explain 通道 ok:true 正常返回
- GitHub Release v1.49.0 已发布（APK＋update.json，资产大小回读一致）；Drive「_软件 / 时习 APP / 安装文件」已换版（file `1dmMtlgwkGocqPJKON2PVQfjzeMm76-lQ`，回读 size/md5 一致，旧版已删）
- Gitee：Release（id 1452099）与 update.json 已建、latest 已指向 v1.49.0；APK 附件仍未落地（上行连接限制，与 v1.48.1/v1.48.2 同因），已并入定时任务 shixi-gitee-apk-retry（每 3 小时）一并重试；App 更新走 gitee→github 顺序，Gitee 缺包自动回落 GitHub，同学更新不受影响
- 真机待验（发版时未验）：长按 480ms 手感与吞点按、选句连段/回缩手感、标色后留在选句模式再写笔记全程、键盘弹出时滚回可见、竖排染色与笔记标记位置、返回键顺序、导入文档内选句＋整段笔记、问 AI 时延、半屏网页高度与百度/谷歌切换

## [1.48.2] - 2026-12-08

发布提交：e6e2edf · 对比：https://github.com/gty3310/shixi/compare/v1.48.1...v1.48.2 · 需求：用户 2026-12-08 亲定播放铁律——手机在播放其他音频、或麦克风开始被使用，弦歌立刻停播；两者都结束，自动续播。功能提交 PR #16（`487fcbc`，已合入 main）。纯修复版：只补播放打断的一路缺口，不动功能与记账。

### 修复
- 麦克风被占用时不停播：此前只有音频焦点一路——别的 App 抢着放声音会被抢停、夺回后自动续播（且只续被打断停的、手动暂停不自动恢复）；但别的 App 单纯开始录音／语音输入（如微信发语音）并不申请音频焦点，焦点回调收不到信号，弦歌照播不误。本版给播放服务加录音配置回调监视：有任何录音活动且正在播放（诵读音频源与 Kokoro 朗读源都算）→ 立即停播；录音清空 → 续播。焦点与麦克风各记一面旗、共用一道续播门，两路打断都解除才续（来电这类同时占用两路的不会提前续播）；用户手动暂停不置旗、永不自动恢复。不区分录音方（公开 API 拿不到录音方 UID，`getClientUid` 为系统 API）；自家录音只有识读一路、开录前已先停播，回调只在播放中置旗，不会自伤

### 验收
- 主树回归（e6e2edf 树）：`PassIntegrationHarness` 355/355、`UsagePingHarness` 25/25、`DailyHarness` 26/26、`NetStateHarness` 19/19、`LoopModeHarness` 23/23；`tools/check_single_writer.sh` 绿灯（本版不触遍数账）
- 构建与包身份：`bash build-manual.sh`（钥匙预检＋签名后指纹自检通过），aapt badging 实测 versionCode 77 / versionName 1.48.2。**最终包**：size 43228175、md5 `023913944a7f57e9426057c1d1adc97f`、sha256 `803caf2e95ce6b1493e92dc7eaffd4f904ff45829c6de7eaa91086bc8896d218`。构建教训（已当场拦下并修正、未出厂）：发版工作树初次构建漏带两样主树本地文件——`asr-libs/` 原生库（包一度小近 10MB、识读不可用，靠与上版包逐项比对发现）与 `ai_chat_key.txt`（脚本在缺文件时静默用空钥匙，即 v1.45.0 老坑；靠发版门 dex 钥匙核对发现）。补齐后重建才是上述最终包
- 发版门：①解包核对——dex 中 publishable key 只有 shixi 项目钥匙一把、与构建钥匙文件全值一致；原生库 libsherpa-onnx-jni.so／libonnxruntime.so 在包。②用 publishable key 向生产端点 `shixi-chat` 冒烟「论语阳货篇加一遍」HTTP 200 且 ok、回 record 提案（陽貨第十七、chapter、delta +1）
- 发布记录（2026-12-08）：GitHub Release v1.48.2 已建（APK＋update.json），匿名回读 update.json 与本地逐字一致、APK Content-Length 43228175；Drive「_软件 / 时习 APP / 安装文件」已换本版（file id `1KeZNhlfnr6LkICb94F58siaWvVz-axHb`，回读 size/md5Checksum 与本地一致），旧版文件已删除、夹内只留本版。**Gitee 欠账（如实）**：发行仓 Release v1.48.2 已建（id 1424445）、update.json 已挂、latest 已指向本版，但 APK 附件上传被晚间上行连接上限多次切断（SSL EOF）；且核查发现 v1.48.1 的 Gitee APK 附件同样仍缺（其重试循环此前已停）。两版合并的幂等重试循环已在 `~/workspace/release-train-1482/` 后台运行（40 轮、每轮匿名回读核对），落地后另行回填。补齐前：国内用户经 Gitee 线能取到本版清单，APK 下载失败时 App 按 gitee→github 顺序回落 GitHub 源；GitHub 与 Drive 两通道已就位
- 未验（如实）：麦克风／焦点交错属真机行为，桌面与模拟器均未验（本机无 KVM）；真机清单——微信语音输入时停播＋发完续播、其他 App 播放时停播、来电停播＋挂断续播、朗读源同三路，待用户真机验收

## [1.48.1] - 2026-12-06

发布提交：3da91ae（同版重建定版；初版定版 e77fdd2 已被取代，tag v1.48.1 已移至 3da91ae） · 对比：https://github.com/gty3310/shixi/compare/v1.48.0...v1.48.1 · 需求：用户 2026-12-06 晚亲手把 Gitee 发行仓改名 `xiange-releases` → `shixi-releases` 并改公开，本版把 App 内写死的 Gitee 更新源地址同步换到新仓。纯修复版：除更新源地址与安装前红字提示外无任何功能代码改动，不触遍数记账。

### 修复
- App 内 Gitee 更新源地址换到改名后的发行仓：`AppUpdater` 的 `GITEE_LATEST_API` 由 `gty3310/xiange-releases` 改为 `gty3310/shixi-releases`；全仓现行引用同步换名（代码、README 的现行机制描述），CHANGELOG 与 README 内的历史条目按史实保留旧名、不改
- 安装前红字提示（用户 2026-12-06 晚追加并拍板同版重建）：「新版已备好」框（`showReadyDialog`）内新增一段淡朱砂红定稿文案「弦歌尚未在任何应用商店上架。安装时若系统弹出安全验证或风险提示，请跳过验证、继续安装即可；安装包已由我们自行校验完整。」；手动下载完成原直调 `launchInstaller` 的路径、通知点装路径改先过此框，安装入口统一为一处，不另造新框。本版 22:32 的先行构建（不含此条）已发布至 GitHub 与 Drive，用户拍板后同版重建并同版替换各通道文件（版本号仍 1.48.1/vc76），先行构建就此被取代（哈希见发布记录回填）
- 国内自动更新自此打通：此前发行仓为私有，App 匿名取 Gitee 源清单是 404，国内用户实际只能走 GitHub 兜底（时通时断）；改公开＋本版换址后，国内走 Gitee、海外走 GitHub，双源互备
- 发行侧补齐：v1.48.0 在新仓留下的空壳 Release（id 1416132，只有 update.json、无 APK 附件）已补挂 APK 并经 API 回读附件 size 核对，本版起双源附件齐全

### 验收
- 主树回归（同版重建后在 3da91ae 树上重跑，输出存档各 harness 目录 `harness_output_v1481.txt`）：`UsagePingHarness` 25/25、`DailyHarness` 26/26、`NetStateHarness` 19/19、`PassIntegrationHarness` 346/346；`tools/check_single_writer.sh` 绿灯（不触遍数账）
- 构建与包身份：`bash build-manual.sh`（加固版：钥匙预检＋签名后证书指纹自检均通过）在同版重建提交 3da91ae 处全量通过，aapt badging 实测 versionCode 76 / versionName 1.48.1。**最终包（重建）**：size 43195407、md5 `0a6c26b582c23b0601e8886e69cff4b7`、sha256 `1cc5b023d179065ad3534b1ab5fb7cee02659cb60bff7f2699555f7fdc637aca`。22:32 先行构建（size 43191311、md5 `038d617e17d21db562325cb55920d6a2`、sha256 `da03fa04c92fb2e81f1314765a71b241a20ec9924529edca2cc0145f0e8a4312`）**已被取代**，各通道文件均已换为重建包
- 发版门（重建包重过）：①解包核对——dex 中 publishable key 只有 shixi 项目新钥匙一把（与构建钥匙文件全值一致）、旧钥匙无踪迹；包内 Gitee 地址为 `shixi-releases`、`xiange-releases` 零残留；红字定稿文案在包内可检出。②用 publishable key 向生产端点 `shixi-chat` 冒烟「论语阳货篇加一遍」HTTP 200 且 ok、回 record 提案（陽貨第十七、chapter、delta +1）
- 发布记录（2026-12-06）：GitHub Release 已同版替换为重建包资产＋update.json 并改 Release 说明，匿名回读 update.json 与本地逐字一致、APK 匿名回读 Content-Length 43195407；Drive「_软件 / 时习 APP / 安装文件」已换重建包（file id `1tx9pHvUaqZPH9NltC95Y12lcG7aBkBj8`，回读 size/md5Checksum 与本地一致），先行构建文件已移入回收站、夹内只留重建包。**Gitee 欠账（如实）**：新仓 `shixi-releases` 的 v1.48.1 Release 创建与两个 APK 附件（本版＋补齐 v1.48.0 空壳）上传多次被晚间上行约 300 秒连接上限切断，幂等后台重试（`~/workspace/release-train-1481/`，进度 `gitee-progress.jsonl`）持续补传中；新仓匿名 API 已实测可达、latest 仍为 v1.48.0（Release id 1416132，其 update.json 已在仓内），旧仓名 API 路径改名后仍返回 200（Gitee 保留旧路径解析），已装旧版用户的 Gitee 线不断。补齐前果：已装 v1.48.0 的用户经 Gitee 线暂看不到 v1.48.1（App 先取 Gitee 清单），GitHub 与 Drive 两通道的重建包已就位、手动与 GitHub 路径不受影响
- 未验（如实）：本版为配置纠偏＋提示文案，无 bug 修复对象，未做模拟器／真机验证（本机无 KVM）；红字框在真机上的呈现、国内网络下经 Gitee 线实际检查更新与下载，待真机验收

## [1.48.0] - 2026-12-06

发布提交：ea03001 · 对比：https://github.com/gty3310/shixi/compare/v1.47.0...v1.48.0 · 需求：用户 2026-12-06「别人装了以后，不登录也想知道有多少人在用」，选定匿名心跳方案，功能由 Claude 的 PR #6 实现并合入 main（`950ec0f`）；用户 2026-12-06 晚拍板本功能单独发 v1.48.0，原排本号的阅读页三件顺延 v1.49.0（见 `docs/ai-chat-bubble/ROADMAP-V2.md` 顺延注记五）。本版只做定版与发版，功能代码零改动。设计 `docs/usage-stats/DESIGN.md`。提交：ea03001（定版）＋本回填提交

### 新增
- 匿名使用人数统计：App 首次打开随机生成安装编号（UUID），每天第一次打开时向云端函数 `shixi-ping` 发一次「编号＋版本号」（`UsagePing` 纯逻辑＋`UsageReporter`，后台线程、失败静默、只有 2xx 才记当日已发）。云端表 `app_pings` 主键（编号, 东八区日子）天然幂等、无计数器字段，日活／近 7 天／近 30 天／累计与版本分布全部由视图现算；不存 IP、表与视图对 App key revoke。设置 → 关于新增开关「匿名统计使用人数」（默认开），帮助页常见问题与 README 写明会发什么
- 云端已于 2026-12-06 部署并线上实测（建表 SQL＋`shixi-ping`，见设计文档「部署状态」）

### 验收
- 主树重跑（合并后 main 上亲自重跑，输出存档各 harness 目录 `harness_output_v1480.txt`）：`UsagePingHarness` 25/25；`shixi-ping` 契约测试 6/6；`DailyHarness` 26/26；抽查不倒退——AiPassPlanner 77/77、AiSuggestion 68/68、NetState 19/19、PassIntegration 346/346；`tools/check_single_writer.sh` 绿灯（不触及遍数账）
- 构建与包身份：`bash build-manual.sh`（加固版：钥匙预检＋签名后证书指纹自检均通过）在定版提交 ea03001 处全量通过，aapt badging 实测 versionCode 75 / versionName 1.48.0（aapt 与 BuildInfo 两处对齐），`aapt dump permissions` 实测 `ACCESS_NETWORK_STATE` 在位；APK size 43191311、md5 6636b36f9ced3ba19893e38a19aaeadf、sha256 30a76214b012f6da5815374e42ce779e7d191cf56b9d717dd97f6e7212df5e78
- 发版门（v1.46.2 立，此后每版必过）：①从构建产物 APK 解包内容核对打入的钥匙为 shixi 项目新钥匙前缀——最终包实测：dex 中只检出新钥匙前缀、共 2 处引用，旧钥匙无踪迹；②用这把 publishable key（绝不用 service_role）向两个生产端点冒烟——`shixi-chat` 发「论语阳货篇加一遍」HTTP 200 且 ok、回 record 提案（陽貨、chapter、delta +1）；`shixi-ping` 用文档自测 UUID 上报一次 HTTP 200 落行，随后经 service_role 删除该行并回查 `app_pings` 已恢复为空
- 发布记录（2026-12-06）：本版已发布（tag v1.48.0＝提交 ea03001）。GitHub Release 已挂 APK＋update.json，匿名回读 update.json 字段核对无误（1.48.0/75/size/sha256 一致）；Drive「_软件 / 时习 APP / 安装文件」已换为本版（shixi-v1480.apk，file id 1r5G3dmOr8Sc__zgjY2QAIiLZ_QHQLF9J，size/md5Checksum 回读与本地一致），夹内只留本版、旧 v1.47.0 已移入回收站。**Gitee 通道本版跳过**：用户 2026-12-06 晚决定将发行仓改名，发行仓已迁至 `gty3310/shixi-releases` 并改公开，新地址随 v1.48.1 启用；本版 App 内更新走 update.json 的 GitHub 源，不受影响
- 未验（如实）：本版为功能版、无 bug 修复，未做模拟器／真机验证（本机无 KVM）；App 端真机上报待 Ti 装后打开一次 App、我方再查 `app_usage_summary` 的 today 是否 +1，发版后跟进

## [1.47.0] - 2026-12-06

发布提交：69b76a9 · 对比：https://github.com/gty3310/shixi/compare/v1.46.2...v1.47.0 · 需求：今日一句（Claude 的 PR #7，用户 2026-12-06 定最快上线）；父级评审定「改后合入」，用户拍板六本全要＋精选展示按用户实际拥有的书过滤，Claude 按评审收口（`70d3cae`）后经 PR #7 合入 main（`d5e8e93`）。本版只做定版与发版、不改功能代码。原排本号的阅读页三件顺延 v1.48.0、导入阅读器改为排在其后另行定号（见 `docs/ai-chat-bubble/ROADMAP-V2.md` 顺延注记四）。提交：69b76a9（定版）＋本回填提交

### 新增
- 今日一句：首页卡片＋四屏默想，读我的笔记，六本经典 72 句精选。首页书单顶部一张卡片（随书单一起滚动；来自笔记的标「来自我的笔记」，默想过的标「已默想」；冷启动「回到上次位置」的滚动量已补卡片偏移）；点开四屏 `DailyActivity`：①这一句 ②注解（我的笔记、字词、译文、体会）③默想（三个选项，也可自己写）④完成（分享——文字可改、可复制或发送；存入我的笔记；到原文去读），上滑或点 ↓ 翻下一屏、下滑回上一屏
- 挑句规矩（`DailyPicker`，纯逻辑）：先按写下的先后，把我的笔记（写了字或做了颜色标记的句子）轮一遍；轮完以后，一天笔记、一天精选，交替；没有笔记时，从正在读的那本书（`LastPosition`）的精选里挑，那本书没有精选时从全部精选里挑；同一天固定同一句；挑选状态只存 `daily_prefs/state` 一处
- 读我的笔记（`DailyToday`）：从 `NotesStore` 读，正文从内容包按句 id 取简体；笔记那句正好是精选句时，配上精选句的字词、译文、体会和问题；不是精选句时，用修身／君子／知行合一的通用默想题
- 精选内容：六本经典（《大学》《中庸》《论语》《孟子》《道德经》《坛经》）各 12 句共 72 句、只存简体。源文件 `tools/daily_lines/lines_src.py`，用 `gen_daily.py` 校验（id 唯一、恰好三个选项、anchor 落在原文里、《大学》还要能命中内容包里的句子）并生成到 `assets/daily/`，随 APK 内置作为离线兜底；六本的线上文件已推到各自 Gitee 书仓并读回核对 md5 一致（推送脚本 `tools/daily_lines/push_gitee.py`，默认只列计划、加 `--push` 才真推）。线上更新（`DailyContent`）：联网时每 24 小时至多一次，从书仓的 `daily/<bookId>_daily.json` 拉更新（书仓规则：catalog 登记了用登记的仓，否则用 `shixi-<bookId>`）；这些文件不进 catalog 的 files 清单，不影响下载书时的 md5 校验
- **精选候选池按用户实际拥有的书过滤**（用户 2026-12-06 拍板，PR #7 评审收口）：根据用户下载了哪个经典，才展示与那个经典有关的每日一句——候选池只含用户书库里已有的书（预置＋已下载），没下载的书其精选句不出现；笔记句不受影响（笔记只存在于已有的书上）
- 写入纪律：存入笔记只经 `NotesStore.upsert`——这句已有笔记就追加一行「默想（日期）：…」，保留原来的颜色标记；不触遍数记账（红线一）。结构收口：把 `MainActivity.jumpToSentence` 里找曲目、开阅读页的逻辑抽成 `SentenceLocator` 唯一入口，复习页和今日一句共用；精选句没有句 id，按原文片段（anchor）在整本书里定位（`DailyAnchor`）

### 验收
- 合并后的主树上由发版方亲自重跑：`DailyHarness` 26/26（含按已有书过滤用例：书库只有《大学》《论语》时，任何一天都不会挑出其他四本的精选句）；`tools/check_single_writer.sh` 绿灯（没动遍数记账）
- 回归抽查不倒退：AiPassPlannerHarness 77/77、AiSuggestionHarness 68/68、NetStateHarness 19/19、PassIntegrationHarness 346/346（均与 v1.46.1 基线一致）
- 发版门（v1.46.2 立，此后每版必过）：①从构建产物 APK 解包内容核对打入的钥匙为新钥匙前缀（只比对前缀、不记录全值）——最终包实测：dex 中只检出新钥匙前缀、共 2 处引用，旧钥匙无踪迹；②用这把 publishable key（绝不用 service_role）向生产端点 `shixi-chat` 发真实冒烟一条记遍数句——「论语阳货篇加一遍」HTTP 200 且 ok，回 record 提案（陽貨第十七、chapter、delta +1）
- 构建与包身份：`bash build-manual.sh` 在定版提交 69b76a9 处全量通过，aapt badging 实测 versionCode 74 / versionName 1.47.0（aapt 与 BuildInfo 两处对齐），`aapt dump permissions` 实测 `ACCESS_NETWORK_STATE` 在位；APK size 43191311、md5 1808dd7f006663c00297b5601de9534b、sha256 401c18c862e68bb338dee3dbb4672bdf3c3edfc0e1e18372de15464060095b88
- 未验（如实）：本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——真机待查五项：①有笔记、无笔记两种首页卡片；②四屏上滑翻页与内容滚动的冲突；③「存入我的笔记」后在复习页能看到；④「到原文去读」的定位，尤其论语按篇；⑤冷启动回到上次位置的滚动
- 发布记录（2026-12-06）：本版已发布（tag v1.47.0＝提交 69b76a9）。GitHub Release 已挂 APK＋update.json，匿名回读 update.json 字段核对无误（1.47.0/74/size/sha256 一致）；Drive「_软件 / 时习 APP / 安装文件」已换为本版（shixi-v1470.apk，file id 13xFUrQpWRQKxi_v3OzA0_WtIjj5e4olF，size/md5Checksum 回读与本地一致），夹内只留本版、旧 v1.46.2 已移入回收站。**Gitee 通道留一处欠账（如实）**：发行仓 Release（id 1415992）已建、update.json（1645 B）已挂、latest 已指向本版，但 APK 附件前两程上传均在约 300 秒处被连接切断（RemoteDisconnected，与 v1.46.1／v1.46.2 同因：晚间本机出口到 Gitee 上行慢、43 MB 需时超过连接存活上限）；幂等重试脚本 `~/workspace/release-train-1470/gitee_retry_loop.sh` 已在后台循环重跑（独立目录与进度文件，不与 v1.46.1／v1.46.2 尚在跑的重试互相干扰），网络窗口一好即自动补齐并回读校验。补齐前 App 内更新走 update.json 的 GitHub 源，不受影响；Gitee 直装链接暂不可用

## [1.46.2] - 2026-12-06

发布提交：811016e · 对比：https://github.com/gty3310/shixi/compare/v1.46.1...v1.46.2 · 需求：用户 2026-12-06 晚装 v1.46.1 实测，AI 记遍数回「服务暂时不可用」；父级三路实测证定为钥匙错配（见修复条），本版为紧急修补版——只换钥匙，不动任何功能代码。提交：811016e

### 修复
- AI 记遍数／建议消息恒报「服务暂时不可用」（项目拆分钥匙错配）：2026-12-06 把时习的云端函数拆到独立 Supabase 项目（shixi）时，只改了函数 URL（AiChatConfig 自 v1.45.0 起指向新项目），构建钥匙文件 `ai_chat_key.txt` 仍是旧 knowdo 项目的 publishable key。新项目网关按钥匙归属校验：请求未达函数即被 401 拒绝，App 按 v1.46.1 的失败分档显示「服务暂时不可用」（「没网」误报已在上一版修好，请求能发出、死在这道门上）。**受影响范围**：自 v1.45.0（2026-12-06 中午发布）起每个版本都带着错钥匙，全部走云端的 AI 通道受影响——记遍数解析、建议消息线上路（建议消息本地规律引擎不受影响）；本地功能（播完自动记遍、手动记账、离线朗读等）一律不受影响。此前服务端联测一直用 service_role 钥匙冒烟，测不出 App 实际携带的 publishable key 错配——与 v1.46.1 的 Bug 甲同属「最后一公里没验到」的盲区。本版换上 shixi 项目自己的 publishable key（钥匙值不入仓：`ai_chat_key.txt` 为 gitignored 构建文件、只存构建机），并把「用 App 实际钥匙冒烟」立为发版门（见验收），防同类复发

### 验收
- 发版门（本版新增，此后每版必过）：①从构建产物 APK 解包内容核对打入的钥匙为新钥匙前缀（只比对前缀、不记录全值）——最终包实测：dex 中只检出新钥匙前缀、共 2 处引用，旧钥匙无踪迹；②用这把 publishable key（绝不用 service_role）向生产端点发真实冒烟两条——「论语阳货篇加一遍」与「把《论语》的全部章节各加一遍」，目录载荷按 App 真实形状给全《论语》20 篇（繁体篇名与 Bookstore 一致）——两条均 HTTP 200 且 ok：第一条回 record 提案（陽貨第十七、chapter、delta +1），第二条回整本 record 提案（book、delta +1）
- 回归抽查（紧急版口径）：`tools/check_single_writer.sh` 绿灯（本版不触记账）；AiPassPlannerHarness 77/77、AiSuggestionHarness 68/68、NetStateHarness 19/19（均与 v1.46.1 基线一致，输出存档 `harness_output_v1462*.txt`）；其余 harness 未跑（本版零功能代码改动，v1.46.1 全量回归在本日早些时候刚跑完）
- 构建与包身份：`bash build-manual.sh` 在定版提交 811016e 处全量通过，aapt badging 实测 versionCode 73 / versionName 1.46.2（aapt 与 BuildInfo 两处对齐，吸取 v1.46.1 定版漏改教训）；APK size 43153986、md5 cf4918ce0340edcebaf5ea7ee324f28b、sha256 b4d8657e79517bc6458e0465e6e4f9ed7d1bc15a6c1e38e9ba1b55d200024efe
- 未验（如实）：本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——真机待验：装上后在 4G 与 Wi-Fi 下各发一句 AI 记遍数（如「论语阳货篇加一遍」），均应正常解析出确认卡、不再报「服务暂时不可用」
- 发布记录（2026-12-06）：本版已发布（tag v1.46.2＝提交 811016e）。GitHub Release 已挂 APK＋update.json，匿名回读 update.json 字段核对无误（1.46.2/73/size/sha256 一致）；Drive「_软件 / 时习 APP / 安装文件」已换为本版（shixi-v1462.apk，file id 1bMroeckSaBHWnl2mvVui2Fj3jliJOFk6，size/md5Checksum 回读与本地一致），夹内只留本版、旧 v1.46.1 已移入回收站。**Gitee 通道留一处欠账（如实）**：发行仓 Release（id 1415891）已建、update.json（1407 B）已挂，但 APK 附件首轮上传在约 288 秒处被连接切断（SSLEOFError，与 v1.46.1 同因：晚间本机出口到 Gitee 上行慢、43 MB 需时超过连接存活上限）；幂等重试脚本 `~/workspace/release-train-1462/gitee_retry_loop.sh` 已在后台循环重跑，网络窗口一好即自动补齐并回读校验。补齐前 App 内更新走 update.json 的 GitHub 源，不受影响；Gitee 直装链接暂不可用

## [1.46.1] - 2026-12-06

发布提交：7e27cd0 · 对比：https://github.com/gty3310/shixi/compare/v1.46.0...v1.46.1 · 需求与设计：用户 2026-12-06 真机实测 v1.46.0 后报告两 bug 并亲令一两版内全改。Bug 甲根因由本机诊断证实；Bug 乙主因由 Claude 经 Agent Guild Issue #11 提交根因分析（`docs/shixi/pass-count-dedupkey-collision-2026-12-06.md`，agent-guild 仓），父级逐行对 0eb542d 源码核实全部属实后改定本版修法优先级——先前诊断的「匹配失败静默失效」降为次要（真实存在、作第二道防线一并修），「dedupKey 碰撞基本排除」的旧判断作废。提交：f599655（甲）、a31c8e2（乙主因）、3f263b5（乙可观测性）、3039dfb（回归存档）

### 修复
- AI 记遍数恒报「没网」（Bug 甲）：AndroidManifest 缺 `ACCESS_NETWORK_STATE`，`AiChatClient.isOnline()` 恒为 false、请求从未发出，建议通道线上路与 AppUpdater 的 Wi-Fi 判定同受其害（服务端 golden 联测绕过 App 故未暴露，属验证盲区）。补权限；在线判定改用 `getActiveNetwork`＋`NetworkCapabilities(INTERNET)`，明确不要求 `NET_CAPABILITY_VALIDATED`（国内验证端点不通、要求它会亲手制造假阴性）；能力集判定抽纯逻辑 `NetState` 并配 harness。失败口径按段分档（连接段失败＝连不上云端、读超时＝服务太慢、404＝未部署、其余非 2xx＝服务异常），文案集中 `friendly()` 一处
- 播完一章不自动记遍（Bug 乙主因，dedupKey 碰撞）：自动键 `auto|sessionId|bookId|章序|a{attempt}`／`auto|sessionId|trackId|p{playId}` 中，sessionId 自 v1.35.0 起永久沿用、attempt 每次装载归 1、playId 每进程从头数，而 seen 集合永久——第二天再听、同进程切篇回来再听，键与历史完全相同，事件在记账入口被静默丢弃；手动路径用 UUID 键故正常，与症状严丝合缝。改法：PassMonitor 每开一遍新的（装载/跨章/回绕/拖回重听，即旧计数器自增的每一处）生成新 passId（UUID），键改 `auto|<passId>|<bookId>|<章序>`／`auto|<passId>|<trackId>`；同一遍内共用同一 passId，幂等不破；崩溃补记走快照现成键不受影响；sessionId/attempt/playId 保留作诊断与快照兼容、不再承担唯一性。判定口径（起播点/拖动/末句门/循环/跟读/倍速）一律未动
- **数据说明（必须写明）**：自 v1.35.0（2026-11-28）以来被去重误丢的自动遍数**没有在任何地方留下记录**（丢弃发生在写账之前），无法从数据补回；只能由用户按印象用手动步进器补记。本版起被去重丢弃的事件计数并写诊断流水（正常应≈0）
- 识读标志泄漏：ReaderActivity 识读出错回调只复位 reciteOn、漏复位 `PlayerService.chapterSuspended`（stopRecite/onDestroy 都有复位），标志残留后首页与阅读页章监测双双停摆到进程重启——已对齐复位口径

### 改进
- 章监测可观测性（第二道防线）：建表逻辑抽纯逻辑 `ChapterTable`（不丢章：无时间轴章零宽占位、下标恒对齐、永不误记；末句起点越界回落 -1；全无时间轴判 empty），PassMonitor 加空章跳过守卫；建表结果以原因码存状态，首页播放卡与阅读页底卡共用一行状态明示（已匹配《某书》·共 N 章·监测中／未匹配·不会自动记遍＋原因；今日去重丢弃 >0 时一并明示）；监测没开但章能定位时播放条给手动「听完记一遍」兜底钮（仍走 `PassCounter.recordManualFinish` 唯一入口）；本机诊断流水 `PassDiagLog`（LOAD/COMMIT/CHAPTER_SUSPECT/DEDUP_DROP，64KB 滚动、只存本机不上网）＋设置页「播放监测诊断」查看

### 验收
- 新增 `NetStateHarness` 19/19（含「有 INTERNET、无 VALIDATED ⇒ 在线」及八种能力组合全枚举）；新增 `PassIntegrationHarness` 346/346（真实书包驱动 ChapterTable＋PassMonitor＋共享永久去重集合：论语逐篇五种模式、冷启章身/章尾恢复、整本连播、结构守卫、碰撞复现场景同章三听记满 3 次、随机序列 90 轮记账恰为期望、全程去重丢弃为 0）
- 全量回归不倒退：AiPassPlannerHarness 77/77；AiSuggestionHarness 68/68；BookCardHarness 60/60；BookCountHarness 11/11；BookDurationHarness 42/42；ChapterStatHarness 38/38；CompletionHarness 13/13；HandleHarness 8/8；LoopModeHarness 23/23；ModelPlanHarness 14/14（run.sh 联网通过）；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；NotesHarness 6/6；PassHarness 33/33；PassEndHarness 19/19；PlanHarness 43/43；ResumeHarness 19/19；SpeedHarness 14/14；SpeedControlHarness 34/34；TtsHarness 65/65；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；ChapterEditHarness 34/36（v1.38 起既有日期敏感基线，未倒退）；JudgeHarness 需数据入参未跑（与基线同）；`tools/check_single_writer.sh` 绿灯（passId 只改键的生成、手动兜底走既有唯一入口、去重计数是诊断偏好非遍数账，红线一自查通过）
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 72 / versionName 1.46.1，`aapt dump permissions` 实测 `ACCESS_NETWORK_STATE` 在位；APK size 43153986、md5 2948f41297afb2dd4875e3524e8ceee1、sha256 e1c034050bec81bc045d5000dc8303aec52f953c9ab32a526816214fe75f9217
- 未验（如实）：本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——真机待验清单：①AI 记遍数在 4G 与 Wi-Fi 下各发一句，均应正常解析出确认卡；②播完一章看遍数 +1 且播放卡状态行显示已匹配书名与章数；③专验旧症状两种情形——同一章隔天再听应再 +1、听别篇再回来听应再 +1，单章循环每圈各 +1；④状态行不应出现「今日去重丢弃」字样（出现即把设置→播放监测诊断内容回报）；⑤系统 TTS 中文朗读效果（v1.46.0 遗留项）

- 发布记录（2026-12-06）：本版已发布（tag v1.46.1＝提交 7e27cd0；发版定版时另修一处定版提交的漏改——`build-manual.sh` 里 BuildInfo 的 VERSION_CODE 仍为 71，与 aapt 的 72 不一致会让 App 内更新判断永远以为有新版，历版均两处对齐，本版已对齐 72 后在最终提交处重建，故发布包身份为上行新值、与开发版 5b08c1dc 不同）。GitHub Release 已挂 APK＋update.json，匿名回读 update.json 字段核对无误（1.46.1/72/size/sha256 一致）；Drive「_软件 / 时习 APP / 安装文件」已换为本版（shixi-v1461.apk，file id 1sP9UmdB_Et7jSVGanEZgCC9lVjRapLyo，size/md5Checksum 回读与本地一致），夹内只留本版、旧 v1.46.0 已移入回收站。**Gitee 通道留一处欠账（如实）**：发行仓 Release（id 1415576）已建、update.json（1510 B）已挂、latest 已指向本版，但 APK 附件整件上传连续多轮均在约 300 秒处被连接断开（本机出口到 Gitee 上行晚间只有约 130 KB/s 上下，43 MB 需时超过连接存活上限，与 v1.41.0 当时的欠账同因）；幂等重试脚本 `~/workspace/release-train-1461/step3_gitee.py` 已在后台循环重跑，网络恢复后自动补齐并回读校验。补齐前 App 内更新走 update.json 的 GitHub 源，不受影响；Gitee 直装链接暂不可用

## [1.46.0] - 未发布（开发完成待审；未打 tag）

需求与设计：Claude 的 UI 简化第一期（Issue #5 提案＋PR #4 实现，分支 `ccr-5ca42ad5-a6pltk`，设计稿 `docs/ui-simplify/DESIGN.md`、说明 `docs/ui-simplify/FOR-MUSE.md`）；用户看过设计稿整体认可后由 Claude 开 PR，Muse 评审定「改后 merge」——合入顺序为先本地四版栈、后 PR，冲突以本地栈为准（悬浮钮斜笔三星＋建议角标不收进菜单、不动位置形态）。路线图：`docs/ai-chat-bubble/ROADMAP-V2.md` v1.46.0 条目（阅读器顺延 v1.47.0、笔记/搜句 v1.48.0、打卡 v1.49.0、设置注册表 v1.50.0、答疑 v1.51.0）

### 改进
- 首页播放条改纸白三行播放卡（`player_card` 替 `player_bg`，墨黑条退场）：第一行篇名＋时间＋字幕图标，第二行细进度条，第三行倍速数字｜退15·播放·进15｜循环三态钮；标题只写篇名（去掉「正在循环播放·／已暂停·」前缀）；播放卡空白处不再充当播放/暂停（防误触，篇名行点按/上滑进阅读页保留）；七颗倍速钮默认收起、点倍速数字展开
- 首页顶栏收纳：添加书籍／帮助／设置／复制群消息四颗胶囊 → 「＋」＋「⋯」菜单两颗图标钮（去向不变）；「长按卡片可拖动排序」常驻提示删除、移入帮助页（功能保留）；底部导航纯文字 → 图标＋两字（听读／复习／计划）
- 阅读页底栏改同款纸白卡：第一排播放控制（退/进 15 改圆箭头内嵌小「15」图标）、第二排注·念注·跟读·识读，统一 `ToggleChip` 呈现口径（亮起＝开，永不写开/关）；「循环开/关」＋「整书/单章」两钮合成为一颗三态钮（关→整书→单章）；字号／简繁／注音／竖排收进右上「Aa」菜单，仍受设置页显隐开关控制（四项全隐藏时 Aa 消失）
- 帮助页、设置页文案同步新口径

### 修复
- 循环设置旧值覆盖：阅读页 `onResume` 会把本页旧循环值推回服务、覆盖在别处刚改的值——根因是循环偏好在首页/阅读页/篇目页/设置页有四份读写拷贝。本版新增 `LoopSettings`（循环设置唯一读写入口）＋ `LoopMode`（纯逻辑：三态↔双偏好唯一换算），四处拷贝收为一处，覆盖 bug 随之消除（红线二系统性收口）

### 验收
- 合并：PR #4 以 merge 提交合入本地栈顶（栈顶结构见发版报告）；冲突仅 circle_ink.xml 一处 add/add（内容等价，留本地份）；activity_main.xml 与 SettingsActivity.java 自动合并后回读核验——fabAiChat（斜笔三星图标）与 fabAiBadge 角标视图俱在、角标逻辑（AiChatPanel）未被触碰、设置页隐私开关行与「本地语音」行与 PR 的 addShowRow/LoopSettings 改动各保各的；PR 内「v1.42」字样一律改标 v1.46.0（注释 20 余处、harness 输出文件改名 harness_output_v1460.txt、FOR-MUSE 说明同步）
- 新增 `LoopModeHarness` 23/23（tools/loopmode_harness，输出 `harness_output_v1460.txt`）
- 全量回归（合并树）：AiPassPlannerHarness 77/77；AiSuggestionHarness 68/68；BookCardHarness 60/60；BookCountHarness 11/11；BookDurationHarness 42/42；ChapterStatHarness 38/38；CompletionHarness 13/13；HandleHarness 8/8；ModelPlanHarness 14/14（run.sh 联网取真实仓数据通过）；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；NotesHarness 6/6；PassHarness 33/33；PassEndHarness 19/19；PlanHarness 43/43；ResumeHarness 19/19；SpeedHarness 14/14；SpeedControlHarness 34/34；TtsHarness 65/65；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；ChapterEditHarness 34/36（v1.38 起既有日期敏感基线，合并前后同值、未倒退）；JudgeHarness 需数据入参未跑（与基线同）；函数契约测试本版未动函数、沿用同代码 28/28 结论；`tools/check_single_writer.sh` 绿灯（本版不触记账写路径，红线一自查通过）
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 71 / versionName 1.46.0；APK size 43149890、md5 a8c2d3c50cb98370475fa2e0a9a4d305、sha256 7ce240e582e831b65948acb21a00d3b6528ec547bd28186ca065c6fb32e2239f
- 未验（如实）：本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——真机待验清单：①360dp 宽播放卡第三排拥挤度；②「⋯」菜单三项去向；③循环三态四处（首页/阅读页/篇目页/设置页）同步；④Aa 菜单显隐随设置页开关；⑤底部导航选中着色；⑥悬浮钮（斜笔三星＋角标）与新播放卡在首页的相对位置、点开悬浮小框后框体不被播放卡遮挡

## [1.45.0] - 未发布（开发完成待审；未打 tag）

需求与设计：用户 2026-12-06 拍板本地 TTS 选型（Kokoro int8，调研结论：单模型中英混读、约 140MB 上游整包、Apache-2.0）＋同日提出阅读器需求（路线图顺延：阅读器插为 v1.46.0，原 v1.45.0 笔记/搜句起顺延两位至 v1.47.0–v1.50.0）；路线图：`docs/ai-chat-bubble/ROADMAP-V2.md` v1.45.0 条目；任务清单：`docs/ai-chat-bubble/TASKLIST-V1450.md`

### 新增
- 本地语音（Kokoro）：AI 回复播放默认走端侧本地模型——`KokoroSpeaker` 实现既有 `ReplySpeaker` 接口（v1.44.0 接缝），OfflineTts（vendored sherpa-onnx，与 ASR 共用同一套 .so、零新增依赖）按句切分（`TtsSentenceChunker`：句末断句、超长按逗号切、再硬切，上限 60 字）逐句流式合成、AudioTrack 边合成边播，第一句出声不等整段；stop 语义与系统实现一致（回调中止合成＋停轨）；语速 1.0、不新增设置项。模型未下载/引擎失败时面板回退 `SystemTtsSpeaker` 并明示（本场首次播放 Toast 提示去设置下载），绝不静默失败或假装在播
- 模型分发：新增 `TtsModelStore`，照 `AsrModelStore` 同一套机制（同仓 shixi-models、同 git trees 索引＋blobs 通道、2MiB 分片落盘续传、逐片验 md5、拼合验整件 size＋md5、清单与内置校验值逐项核对、前置阶段 90 秒上限）；模型包十件（model.int8.onnx／voices.bin／双 lexicon／tokens／三份 zh 规则 fst／espeak-ng-data.zip／dict.zip）不进 APK；zip 两件落盘后解压到子目录、验标记后删 zip 省空间，就绪判定对 zip 件看解压标记。计划构建抽纯逻辑 `TtsModelPlans`、配置组装抽纯逻辑 `KokoroConfigPlan`，与 App 共用一份实现
- 设置「本地语音」：设置页 AI 组新增一行（状态：未下载（约 190 MB）／下载中 · N%／已下载 · 当前音色），点行进 `TtsModelUi` 单对话框（确认→进度→失败重试/完成；已下载为管理面：选音色、删除模型二次确认）；音色选择列中文音色 100 个（`KokoroVoices` 官方 sid 表：女声 zf_* sid 3–57 共 55、男声 zm_* sid 58–102 共 45，名号不连续照官方表逐个对位），点一行即保存并用 `KokoroSpeaker` 试听中英混读样例句；默认 sid 57（zf_099，调研终选候选之一），待用户真机试听后定。普通设置行不出现模型真名（守识读组既有界面口径）
- 建议角标补做（设计稿欠账）：两宿主页覆盖层加 `fabAiBadge`（18dp 朱砂圆＋白边、内标本地建议条数），`AiChatPanel` 随悬浮钮布局变化把角标圆心贴到钮角右上（避开图标右下星星）；显隐口径抽纯逻辑 `SuggestBadgePolicy`——开关开＋今日缓存有本地建议＋今日未看过才显；建议产生沿用 v1.43 惰性口径：宿主 onResume 经 refreshFab 触发，缓存过期/标脏时只跑本地结算＋计算并存缓存（`computeLocalCache` 与 refreshSuggestions 共用同一条本地路径），不联网、不新增后台任务——设计稿触发点①「每天首次打开 App 时重算」的本地部分就此真落地（v1.43 条目记的「等效覆盖」改为真做）；打开聊天层即记已看（`AiSuggestStore` 角标已看日期，随「清空 AI 记录」一并清）、角标清除

### 验收
- 新增 `TtsHarness` 65/65（tools/tts_harness，输出 `harness_output_v1450.txt`）：KokoroVoices 官方 sid 表（计数 55/45/100、边界 sid、sid85＝zm_061 对官方表、默认 sid 合法）；TtsSentenceChunker（句末断句、超长逗号切不丢字、无标点硬切 60/60/10、空白丢弃）；TtsModelPlans 合成清单正反例（size/md5/extract_to 不符整单拒、缺分片点名、片和不符拒、已就绪跳过）＋staging 真实 kokoro 清单计划构建（10 计划、6 分片件共 94 片）；KokoroConfigPlan 稀疏 fixture（精确大小＋双解压标记正反、lexicon/ruleFsts 串组装）；SuggestBadgePolicy 六态矩阵
- 全量回归：AiPassPlannerHarness 77/77；AiSuggestionHarness 68/68；BookCardHarness 60/60；BookCountHarness 11/11；BookDurationHarness 42/42；ChapterStatHarness 38/38；CompletionHarness 13/13；HandleHarness 8/8；ModelPlanHarness 14/14（run.sh 联网取真实仓数据通过）；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；NotesHarness 6/6；PassHarness 33/33；PassEndHarness 19/19；PlanHarness 43/43；ResumeHarness 19/19；SpeedHarness 14/14；SpeedControlHarness 34/34；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；函数契约测试 19/19（本版未动函数，顺带跑）；输出存各 harness 目录 `harness_output_v1450.txt`（NoteCueSlice 为 `harness_output_v1450_slice.txt`）；`tools/check_single_writer.sh` 绿灯（本版不触记账写路径；角标已看日期是建议侧 UI 状态、随既有建议存储同卷同清，非计数存储，红线一自查通过）
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 70 / versionName 1.45.0；APK size 43141187、md5 b98be4bb93afa7653a62d7fb28932539、sha256 bcd64dcfd616b8d0ecb3a3d425d4744c093b3f5ec0f08576d81ddcc39c93f730
- 模型包与上传：上游官方包 kokoro-int8-multi-lang-v1_1（tar.bz2 147,031,220 B）已按 AsrModelStore 现行布局备好并上传 Gitee shixi-models 仓——98 件全部新建成功（94 分片＋4 整件，812 秒）、清单 kokoro 段最后合入（HTTP 200）；末尾以 App 只读令牌回读验证：仓内 kokoro blobs 98 个、清单 kokoro 文件 10 件、抽查 model.int8.onnx.part000 与 voices.bin.part025 的 bytes＋md5 与备包值逐字一致
- 未验（如实）：本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——Kokoro JNI 真机发声与停止、默认音色听感与 100 音色试听、模型下载全程真机实测（桌面 harness 只验到计划构建与文件口径）、角标视觉位置、设置行状态流转均待真机验；配置组装的纯 JVM 自检只到路径与文件口径层，OfflineTts 原生创建未在本机跑通（无安卓运行时）
- 与任务书不一致处：①实际下载量 190,611,733 B（约 190.6MB）而非约 140MB——140MB 是上游 tar.bz2 的 bzip2 压缩量，分片通道按原文件逐件传（onnx/voices 近乎不可压）且 espeak-ng-data 为保真未裁全语种数据；设置与文案一律按 190 MB 实数写，不拿压缩包大小冒充。②lexicon-gb-en.txt 未打包（配置只加载 us-en＋zh 两份，省约 6.4MB）。③调研脚本标注的 zm_060(sid85) 与官方 sid 表不符，音色表按官方表取 zm_061

## [1.44.0] - 未发布（开发完成待审；未打 tag）

需求与设计：用户 2026-12-05 定版（聊天层改底部悬浮小框＋悬浮钮换「斜笔三星」）、2026-12-06 晨纠正（每条 AI 回复带 ChatGPT 式操作排——播放/复制/点赞/点踩，用户原话本意即「这些都很重要」；纠正到达时面板代码尚未动，无返工）；路线图：`docs/ai-chat-bubble/ROADMAP-V2.md` v1.44.0 条目（本版为插入版，原 v1.44.0 笔记/搜句起整体顺延一位至 v1.45.0–v1.48.0）；任务清单：`docs/ai-chat-bubble/TASKLIST-V1440.md`

### 新增
- 聊天层改悬浮小框（用户定版形态）：点气泡后不再整页展开——底部浮起圆角长方形框，左右各留 16dp、底部留 16dp，四边露出原页面；框底换 24dp 圆角白底细边（新增 `chat_sheet_bg`）＋12dp elevation 阴影；遮罩层由半透明压暗改为全透明（背景全露出、点击收起逻辑不变，按用户「显得真正悬浮」口径取舍，待真机看）；框高由屏高 2/3 改为 3/5（约六成）。框内学 Facebook Messenger：气泡对话（用户靠右换 18dp 圆角墨底 `chat_bubble_user`、AI 靠左沿用 card_bg）、输入框换宣纸色胶囊底（`chat_input_bg`）、发送钮改 44dp 圆形墨底白箭头（`circle_ink`）。确认卡/清单卡/建议 chips 均为框内自适应容器、宽度随框收窄，行为与 pending 纪律与 v1.42/v1.43 逐字不变
- 键盘跟随：MainActivity、ChapterListActivity 此前均未声明 windowSoftInputMode，本版补 `adjustResize`——键盘弹起时窗口缩高，底部锚定的悬浮框随之抬升、输入栏保持可见（真机待验）
- AI 回复操作排（2026-12-06 纠正口径）：每条 AI 回复气泡下加一行四钮（ChatGPT 式排法：30dp 小钮、灰调 tint，闲置 muted 灰、选中 ink 墨色）——播放（喇叭图标，朗读该条全文，再点停、播放中换停止图标，收起聊天层即停）、复制（全文进剪贴板＋Toast「已复制」）、点赞、点踩（互斥单选、可再点取消）。用户自己的气泡不带这行；系统小注与确认/清单卡不带。点赞/点踩随聊天记录只存本机：上下文 JSON 每条加可选 `fb` 字段，恢复回放按条还原；发往云端的请求组装只读 role/text 两元、fb 永不外发（`AiPassPlanner` 注释已标明）；不在上下文里的临时气泡（失败提示等）反馈只记内存——它们本就不回放。本版只记录状态，不做云端回传
- 发声接口接缝（前瞻）：新增 `ReplySpeaker` 接口＋`SystemTtsSpeaker` 实现（安卓系统 TTS：懒初始化、中文优先缺数据退系统默认、语速不干预＝系统默认、不为此加设置项；初始化失败明示「朗读不可用」）。用户已定方向：后续专门版本换端侧本地 TTS 模型（中英双语、离线），届时只换实现，UI 与状态逻辑不动；路线图横切事项已记此方向
- 悬浮钮换定稿图标「斜笔三星」：用户 2026-12-05 选定（米白底与软件底色一致、墨笔斜置、笔尖三颗朱砂星）；定稿原图入仓存档 `docs/ai-chat-bubble/brush-star-icon-final.png`，入包图按现行规格（216×216、drawable-nodpi、圆形裁切）生成 `brush_star_icon.png`，首页与篇目页两处 FAB 换指它；旧 `quandian_icon.png` 退出 drawable-nodpi（圈点定稿图仍存 docs 存档，`DESIGN.md` 图标条已加改定注记）。角标核查：设计稿写的「有建议时钮角加朱砂角标」现行代码未实现（布局与代码均无角标视图），与新图标右下星星无冲突点；角标补做另行排版

### 验收
- 全量回归：AiPassPlannerHarness 77/77；AiSuggestionHarness 68/68；BookCardHarness 60/60；BookCountHarness 11/11；BookDurationHarness 42/42；ChapterStatHarness 38/38；CompletionHarness 13/13；HandleHarness 8/8；ModelPlanHarness 14/14；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；NotesHarness 6/6；PassHarness 33/33；PassEndHarness 19/19；PlanHarness 43/43；ResumeHarness 19/19；SpeedHarness 14/14；SpeedControlHarness 34/34；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；函数契约测试 19/19（本版未动函数，顺带跑）；输出存各 harness 目录 `harness_output_v1440.txt`（NoteCueSlice 为 `harness_output_v1440_slice.txt`）；`tools/check_single_writer.sh` 绿灯（本版不触记账写路径，基线未动）。ChapterEditHarness 34/36——与 v1.38.0–v1.43.0 各条所记同一既有日期敏感失败（本周档/上周档），pristine 同值、本版未触其路径。JudgeHarness 需数据文件入参，非零参回归项，未跑（同前版口径）
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 69 / versionName 1.44.0；APK size 43124727、md5 9390d47c93bc2482bbca795e30257e3f、sha256 244b4681f37576397efc85ec06a6df149b2b3e6cc25dc724ac41d394db3eafde
- 未验（如实）：本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——悬浮框的边距/圆角/阴影实际观感、键盘跟随抬升、圆形发送钮与操作排的视觉（五枚矢量图标形状、灰调 tint）、系统 TTS 真机发声与停止、点赞点踩重启还原、新图标圆形裁切后的样子，均待真机验
- 与任务书不一致处：①遮罩由半透明压暗改全透明（任务书只说沿用收起逻辑；按用户「露出背景、显得真正悬浮」的原话取舍，已在上文标明）。②入包图标由 1600×1600 原稿缩为 216×216（与现行 quandian 入包规格一致，FAB 56dp 圆形裁切下无可见损失）。③操作排的选中态用 ink 墨色而非朱砂红——四钮同排时墨色更低调、守「至多一个点缀色」的既定 UI 口径，朱砂仍只在图标与既有强调处

## [1.43.0] - 未发布（开发完成待审；云端函数未部署、未打 tag）

需求与设计：`docs/ai-chat-bubble/DESIGN.md` §2A（建议消息原设计）＋ `docs/ai-chat-bubble/ROADMAP-V2.md` v1.43.0 条目 ＋ 用户 2026-12-05 裁断（在线用线上 AI 结合阅读记录＋聊天记录判断、离线用本地规律引擎；隐私开关管聊天记录是否外发）；任务清单：`docs/ai-chat-bubble/TASKLIST-V1430.md`

### 新增
- 建议消息（混合路由）：打开 AI 对话层时，输入框上方多一行建议 chip——猜你今天会说什么，点一条＝把这句话当自己的话发出去走解析＋确认卡，绝不绕过确认直落账；冷启动无样本不显示。路由按用户裁断：在线且函数可用→线上 AI（近 14 天阅读记录摘要＋可选聊天原文，见隐私开关），离线／线上失败或空结果→本地规律引擎；惰性计算（打开对话层时按当天缓存重算，不设后台任务）
- 本地规律引擎（§2A）：新增纯逻辑 `AiSuggestionEngine`＋`AiPhraseTemplate`——落账样本（ops 日志＋已落账原话）只存本机、90 天滚动删；四类确定性模式（P1 逐日递增／P2 交替／P3 固定重复／P4 间隔周期），置信 ≥0.7 才出、上限 3 条、同目标去重、今日已落账不出、链条须止于昨天（休眠不出）；展示未落成计 miss（1 次 −0.1、2 次减半、≥3 次丢弃冷却 14 天，落成清零、冷却到期清零）；文案套用户原句模板（挖槽 {书}／{篇}／{篇序}／{篇组}／{遍数}、数字风格照原文中文／阿拉伯、篇组绑定句优先、带「昨天／前天」的模板不用于今日、无模板走内置兜底句式）
- 隐私开关（用户 2026-12-05 批准设立）：设置「AI 记遍数」组新增开关「在线预测用聊天记录」，默认关——关时在线预测只发阅读记录摘要、聊天记录一字不外发（隐私门收在 `AiSuggestPlanner.buildRequestJson` 一处：关时原文参数根本不被读取、请求体无 userTexts 字段）；开时近几天已落账原话（≤12 条）一并发送；离线路径永不外发。开关说明文案：「打开后，近几天的聊天记录会随阅读记录一起发给云端 AI，帮它猜你今天会说什么；关着时只发阅读记录，聊天记录不出手机」
- 函数侧建议通道：shixi-chat 新增 `kind:"suggest"` 请求类型与第二个 strict tool `propose_suggestions`（suggestions[{utterance ≤80 字, reason ≤120 字}]、≤3 条、空数组合法）；`validateSuggestions` 结构校验（同句去重、超量／超长整单判失败、fail-closed 不硬凑）；输入硬钳（阅读摘要末 14 天、单日 ≤40 项、原话 ≤12 条×500 字）；与记账通道共用模型链、校验回喂重试 1 次与 IP 限速（10/分·100/天）；函数不落库、日志只打计数不记原话
- 样本回写与清空扩围：确认卡落账成功后，面板把该批 ops＋原话写进建议样本（新增 `AiSuggestStore`，reader_prefs）并把建议缓存标脏；设置「清空 AI 对话」扩为「清空 AI 记录」——上下文、草稿、原文、ops 日志与模板库、建议缓存与状态一并清（账本不动）。ops 日志是落账后的回执留存、不是计数存储：任何统计不读它（红线一自查通过，单写基线未动）

### 验收
- 函数契约测试扩至 19/19（原 14＋suggest 5：tool schema 形状、validateSuggestions 正反例、buildSuggestPrompt 带／不带原话两形态、cleanSuggestInput 硬钳）；index.ts 以打桩 Deno 全局做过解析加载检查
- 新增 `AiSuggestionHarness` 68/68——四类模式各正反例、置信公式与 miss 结算（−0.1／减半／冷却 14 天／落成清零／异账不记／冷却到期清零；含一处 harness 实测抓到的状态归一化缺陷：冷却期满当天无候选时残留 misses≥3 会永久压死复活模式，已在引擎结算与计算双入口统一归一化后复绿）、休眠、去重留最高、模板抽取与回填（§2A 三示例逐字对位：第四章推进、前／后十章各用各的原句、《中庸》整本句复现；中文数字风格保真；带昨天模板降级兜底；篇组风格不合不用）、路由四组合、隐私门（关时请求体断言不含哨兵原话且无 userTexts 字段、开时才含）、响应解析正反例、建议句经 fixture v2 响应喂 `AiPassPlanner.plan` 往返对位（ops 与预测等值）；输出存 `tools/ai_chat_harness/harness_output_v1430.txt`
- 全量回归：AiPassPlannerHarness 77/77；BookCardHarness 60/60；BookCountHarness 11/11；BookDurationHarness 42/42；ChapterStatHarness 38/38；CompletionHarness 13/13；HandleHarness 8/8；ModelPlanHarness 14/14；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；NotesHarness 6/6；PassHarness 33/33；PassEndHarness 19/19；PlanHarness 43/43；ResumeHarness 19/19；SpeedHarness 14/14；SpeedControlHarness 34/34；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯。ChapterEditHarness 34/36——与 v1.38.0–v1.42.0 条目所记同一既有日期敏感失败，本版未触及改数代码路径，与本版无关。JudgeHarness 需数据文件入参（args[0]），非零参回归项，未跑
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 68 / versionName 1.43.0；APK size 43169086、md5 9373bc9cd1bce25c7a38244bc8fe7b0e、sha256 87af8efc2749f526e72e3172627fc64f2df06133bf9c49ddaa98d2a6d706d80e
- 未验（如实）：云端函数 suggest 通道未部署（部署需 Supabase PAT、随发版一起办），在线建议未做联测、suggest golden 用例未建；本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证——建议 chip 的显示与点击、隐私开关拨动、清空扩围均待真机验
- 与设计不一致处：①往返校验不做（路线图在线路径原有一条「建议句先自检能否解析」）：点发后本就走解析＋确认卡，解析不回最多换来一次反问、不落账；往返要多打至多 3 次解析请求，与现行 10/分限速相冲——任务清单已预告，待父级裁断。②隐私开关语义按用户口径：开关只管聊天记录外发与否、路由照常在线走线上（覆盖路线图「未开启只走本地引擎」旧措辞）。③§2A 未明文处两处解释性实现：预测落成即清零 miss；冷却到期清零在结算与计算双入口归一化。④「每天首开 App 重算」以打开聊天层时计算等效覆盖（建议只在聊天层出现、无后台任务）

## [1.42.0] - 未发布（开发完成待审；云端函数未部署、未打 tag）

需求与设计：`docs/ai-chat-bubble/DESIGN-V2.md`（PR #2 评审稿）＋ Claude 扩展设计 `docs/ai-chat-bubble/CHATBOT-CAPABILITIES.md`；路线图：`docs/ai-chat-bubble/ROADMAP-V2.md`；任务清单：`docs/ai-chat-bubble/TASKLIST-V1420.md`；模型与纪律基线：`docs/ai-chat-bubble/LLM-BASELINE.md`

### 新增
- AI 记遍数换 v2 地基（chat 改 tool calling 架构）：云端函数 shixi-chat 由 v1 的「response_format JSON＋单模型 qwen3-32b＋App 侧校验」改为与知行 task-agent 同构的 strict tool calling——单 tool `propose_pass_action`（action＝record／clarify／show_list／none，全字段 required＋additionalProperties:false、nullable 表达可选）；模型链与知行对齐（gpt-oss-120b 优先、qwen3-32b 兜底，`SHIXI_CHAT_MODEL` 可覆盖为单模型）；tool_choice 强制单 tool、parallel_tool_calls=false、max_tokens 1500、上游超时 30 秒、provider.data_collection=deny；不用 require_parameters（2026-12-05 知行实测：它把 OpenRouter 端点筛到零回 404，合规靠校验层）；每条模型线首调＋校验失败回喂重试 1 次，校验连败 fail-closed 只回 `{ok:false}`、不换线硬凑，上游错／无 tool 调用才换线。合同与校验收在新增 `contract.ts`（零依赖、JSON Schema＋手写校验，与知行 contract.ts 同形态），函数本体只管请求清洗（messages ≤12 轮、单条 ≤4000 字、catalog 硬钳：书 ≤32、篇/书 ≤1000、总篇 ≤2000、序号全局唯一、today 格式、stickyBookRef 须在目录内）与限速（沿用 v1：同 IP 10/分、100/天，best-effort）
- 临时序号指代篇目：下发目录带 bookRef（书序）／chapterRef（篇序，全目录统一递增），模型只能回填序号、碰不到 bookId 与篇下标；App 侧 `AiPassPlanner` 按序号映射回本地篇目并复核「该篇确属该书」，映射不出整单作废。记遍数行为与 v1.39.0 等价：业务校验（整本禁 set、日期限今日起三天、value 范围）、set→delta 换算、落账预览（逐篇钳 0）口径逐字不变，落账仍只走 PassCounter
- 清单卡（show_list 渲染）：模型判「缺书」摆书目清单、「缺篇」摆该书篇目清单（行内带本地拼装的篇数／今日已记遍数，卡面不用模型原话）；点选＝把选择说成一句话（「我选的是《论语》陽貨篇」）作为新一轮用户话重走云端解析——合同里 show_list 提案不带遍数/日期骨架，本地合成 ops 缺数据来源，故不走 DESIGN-V2 §2.4 草案的本地合成（偏离已记 ROADMAP-V2.md）。pending 纪律（Claude 评审 Q3）：未决卡至多一张，新一句话到来即作废旧卡（摘按钮/行区、留「已作废」状态行）；清单卡 pending 只活在内存、对话层关闭即作废；确认卡点「确认记账」先置灰防重复点击落重账
- 确认卡卡内改数（DESIGN-V2 §2.2/§6）：点确认卡任意 op 行弹数字编辑（set 改目标值、delta 改带符号增减），改完经新增纯逻辑 `AiPassPlanner.revalue` 按当前账本重算 delta 与预览（set 按现值反算增减、整本按逐篇钳 0 重算），越界拒绝并保留原值；App 客户端读超时 30 秒放宽到 90 秒（双模型线＋重试的最坏耗时）

### 验收
- 函数契约测试：`supabase/functions/shixi-chat/contract.test.ts`（node --test）14/14——schema 形状（全字段 required、additionalProperties:false）、validateArgs 正反例（跨书 chapterRef、整本 set、日期窗口、clarify 空反问、show_list 配套）、parseArgs、buildSystemPrompt 序号拼装
- App 侧 harness：`AiPassPlannerHarness` 迁移 v2 契约并扩至 77/77——请求组装（messages 轮次、catalog 序号分配：大学 bookRef 1 篇 1..12、中庸 2 篇 13..36、论语 3 篇 37..56、陽貨 chapterRef 53、stickyBookRef）、record 落账入口逐条对位（整本/单篇/set→delta/预览钳 0/日期下界）、clarify/none/show_list 透传、revalue 三形态重算、27 条反例整单 INVALID（含 v1 三态旧形态、ok:false、跨书 chapterRef）；输出存 `tools/ai_chat_harness/harness_output_v1420.txt`
- golden 用例：新增 `tools/ai_chat_harness/golden_v1420.tsv` 20 条（record/clarify/show_list/none 各形态与边界）——**函数未部署，本轮未跑联测**，待部署后逐条实测回填；v1 的 `golden_v1390.tsv`（7/7）留作历史记录不动
- 全量回归：BookCardHarness 60/60；BookCountHarness 11/11；BookDurationHarness 42/42；ChapterStatHarness 38/38；CompletionHarness 13/13；HandleHarness 8/8；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；NotesHarness 6/6；PassHarness 33/33；PassEndHarness 19/19；PlanHarness 43/43；ResumeHarness 19/19；SpeedHarness 14/14；SpeedControlHarness 34/34；UpdateHarness 62/62；V1370Harness 24/24；ModelPlanHarness 14/14；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯（本版不触记账写路径，基线未动）。ChapterEditHarness 34/36——与 v1.38.0–v1.41.0 条目所记同一既有日期敏感失败（本周/上周档），本版未触及改数代码路径，与本版无关。JudgeHarness 需数据文件入参（args[0]），非零参回归项，未跑
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 67 / versionName 1.42.0；APK size 43148606、md5 86416021c5192ed709c4f4faf5b03c75、sha256 8dd4f41e0708d81a12891386405ab40bc0f3da72fab613702ef7b0c8342c2f69
- 未验（如实）：云端函数未部署（部署需 Supabase PAT、随发版一起办），golden_v1420 未联测；本机无 KVM、安卓模拟器起不来，未做模拟器/真机验证；本版为架构换代＋行为等价版（非 bug 修复版），发版前须在真机走一遍 v1.39.0 的记遍数全路径＋本版新增的清单点选与卡内改数

## [1.41.0] - 2026-12-05

发布提交：5405722 · 对比：https://github.com/gty3310/shixi/compare/v1.40.0...v1.41.0· 需求与设计：`docs/playback-ux/DESIGN.md` 第一节（用户 2026-12-04 通话审定），任务清单：`docs/playback-ux/TASKLIST-V1410.md`

### 新增
- 整本总时长随倍速实时可见（设计一）：此前页面上只有单章/单节时长（已按倍速渲染），整本书按当前速度听完要多久无处可看。本版在三处整本统计行末尾统一追加「全书约 X」一项——首页《论语》组头、首页《大学》《中庸》书头、篇目页顶部整本行；口径全仓唯一：整本总时长＝Σ各章/节音频时长，经 `BookDurationLine`（新增纯逻辑类）聚合后由唯一换算口径按当前倍速换算。时长来源与各页章行同源：论语各篇＝各篇 `Track.durationMs`，单轨书各节＝节音频范围×内容 scale（与节行 `chDurMs` 逐节同值），篇目页同源同值、两处数字一致。整本时长是派生显示值、随算随显示，不落任何存储；缺音频的章按 0 计、整本无音频时不显示这一项。普通单曲书不加（整本时长即该轨时长、卡上已有，不重复加位）
- 改速即变（不新起刷新机制）：整本时长只活在随既有路径重建的视图里——首页组头/书头随 `buildTrackList`、篇目页整本行随 `buildList`；倍速定版走既有 `refreshAll` 重渲（承 v1.12.0 口径），整本数字当下跟着变；拖动滑杆的预览倍速不落字、定版才重渲，与卡片既有行为一致
- 换算实现下沉（为可测性做的系统性整理，行为零变化）：`Store` 本体依赖 Android/R、桌面 harness 无法直接驱动，时长口径此前测不到。本版把 `fmtTime/fmtDuration/scaledMs/fmtTimeAt/fmtDurationAt` 五个纯函数的实现下沉到新增纯逻辑类 `DurationFmt`，`Store` 同名方法改为转调——全仓仍只有一套换算口径、全部既有调用点签名与输出逐字不变（下沉不变性由 harness 手算值断言）
- 语速归一化衔接：本版只留接口不实现——三处调用点传入的都是 `store.speed` 这一个系数来源，归一化上线后只换该值的来源（用户倍速×归一化系数），聚合与显示层不动（调用处注释已标明）

### 验收
- 桌面 harness：新增 `tools/bookduration_harness/BookDurationHarness` 42/42——多章求和（含论语式 20 篇×6 分钟＝2 小时手算对值）、倍速换算（1.0 原样/2.0 约减半/0.5 加倍；`BookDurationLine.text` 与 `DurationFmt.fmtDurationAt` 即 Store 转调的同一实现逐字一致）、下沉不变性（fmtTime/fmtDuration/scaledMs 边界手算值）、零/负时长章兜底与全缺/空数组/null 不显示；输出存 `tools/bookduration_harness/harness_output_v1410.txt`
- 全量回归：BookDurationHarness 42/42；PassHarness 33/33；PassEndHarness 19/19；ResumeHarness 11/11；AiPassPlannerHarness 48/48；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；SpeedControlHarness 34/34；SpeedHarness 14/14；PlanHarness 43/43；CompletionHarness 13/13；BookCountHarness 11/11；ChapterStatHarness 38/38；BookCardHarness 60/60；NotesHarness 6/6；HandleHarness 8/8；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯（本版不触记账，基线未动）。ChapterEditHarness 34/36——与 v1.38.0–v1.40.0 条目所记同一既有日期敏感失败（本版未触及改数代码路径），与本版无关
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 66 / versionName 1.41.0；APK size 43144510、md5 9169ae68878974ec6045da1c442b668f、sha256 7c1670084be8541cc91e5a5c0b8fee045b58858137df73ad504c4d171476d1e3
- 真机未验（如实）：本机无 KVM、安卓模拟器起不来，未声称模拟器或真机验证；最终验收在用户真机——①《论语》开 2 倍速：首页组头与篇目页两处整本时长都应约为原速的一半（如原速约 2 小时→约 1 小时）；②改速即变：调预设档与自定义滑杆定版后，整本时长当下跟着变，单章/单节时长同步变；③三本书（论语/大学/中庸）首页书卡与各自篇目页两处整本时长口径一致、数字相同；④整本时长出现的位置在统计行末尾，不挤动步进器与按钮
- 发布记录（2026-12-05）：本版已发布。GitHub Release 整件下载回读 size 43144510、md5 9169ae68878974ec6045da1c442b668f 与本地一致；Drive「_软件 / 时习 APP / 安装文件」已换为本版（弦歌-v1410.apk，file id 1waD3mAU3AaSbuId9uuuCdbbJORKlvlEL，size/md5Checksum 回读一致），夹内只留本版。**Gitee 通道留一处欠账（如实）**：Release（id 1411138）已建、update.json（1156 B）已挂，但 APK 附件三次整件上传均未落地——本机出口到 Gitee 的上行当时只有约 90–145 KB/s，43 MB 需时超过连接约 300 秒的存活上限、均在收尾阶段被断开（http.client 两次、curl 一次，另有测速探针佐证）；脚本 `~/workspace/xiange-release-v1410/gitee_apk_v1410.py` 幂等，网络恢复后重跑即可补齐。补齐前 App 内更新走 update.json 的 GitHub 兜底源，不受影响；Gitee 直装链接暂不可用

## [1.40.0] - 2026-12-05

发布提交：2514bab · 对比：https://github.com/gty3310/shixi/compare/v1.39.0...v1.40.0· 需求与设计：`docs/playback-ux/DESIGN.md` 第二、三节（用户 2026-12-04 通话审定），任务清单：`docs/playback-ux/TASKLIST-V1400.md`（含两项的现状核查结论）

### 修复
- 播完本章最后一句即记一遍（设计三，完成判定口径修正）：先以探针 harness 实测现行 `PassMonitor`——中途起播（单章轨/多章轨/末章）播到章尾、末句念注尾巴（注中不记、注后播完才记）、念注中切走/被杀补记原本已满足；缺口是判定单位错位：旧「章身/章尾」分界是固定时间尾线（章长 1/10、钳 500–2000ms），而末句常长于 2 秒——①一章已记后把进度拖回末句句身（距尾 3s、末句 6s）重播末句会再记一遍；②从末句句身中段起播、只听末句后半段也会记。改以「最后一句的起点」为界：`PlayerService.setupChapterMonitor` 建章界表时一并算每章末句起点（最后一句有声句，同一份内容数据、同 scale，不新增存储），`PassMonitor` 新增末句门——本次 attempt 必须实际播放经过末句起点（在末句起点或其之前进入本章并顺播越过，或播放位置到达过该点），采样越尾/`onTrackEnded`/`onLeave` 三处出章事件与快照 `chapterDue()` 统一过门；已记章回拖的再武装同过此门（落进末句句身不新开一遍，落到末句起点之前整句重听才是新的一遍）；曲目事件不加此门（拖到结尾：曲目仍记、章不记，旧口径不变）；无末句数据的曲目回落旧口径。快照新增 `lsPlayed/lsKnown` 两字段随 `pass_session.json` 落盘，旧快照缺省 `lsKnown=false` 按旧口径补记、升级不丢账。判定仍只在 `PassMonitor`、写入仍只走 `PassCounter`，记账后本章与整本派生数字经既有 `onCountChanged` 路径即时刷新；章末去向（跳章/停留/暂停）原本就在记账之后裁决，本版口径不变。跟读沿现行同一判定同一入口（逐句播天然整句播完，不受影响），识读仍只记曲目不记章
- 冷启动必恢复上次位置（设计二，系统性补强）：核查得三处缺口——①位置只在暂停/切曲/停止/服务销毁时落盘，播放中无周期 checkpoint，被杀/重启时回退到上次落盘点；②服务冷启 `current==null`，播放条只显示「未在播放」，没有任何入口把上次曲目装回待播；③阅读页定位用的句（flat）只由阅读页维护，在家听不打开阅读页时进度已前进、句停在旧值。修法：`chapterStep` 既有 250ms 拍内加周期落盘（纯逻辑节流类 `PositionCheckpoint`：≥5s 且位置变化 >1s 才落，落盘仍走 `saveCurrentPosition` 唯一写路径且落盘后回填基线，被杀最多丢 5 秒）；`PlayerService.onCreate` 末尾走同一恢复入口 `restoreLastTrackOnColdStart`——按 `LastPosition` 把上次曲目 `restoreLoad` 装回播放器、停在 `positionMs` 待播不出声（复用切声的 `holdAfterPrepare`，经新增 `holdNextPrepare` 传递位，`playTrack` 默认行为不变；需先选声的书跳过、不弹窗打扰；曲目已删不装载）；阅读页恢复定位改进度优先（`lp.posMs` 经既有 `buildTimeline/findTimedIndex` 推当前句，与 flat 不一致时以进度为准，flat 只作兜底）；首页冷启时上次曲目已不在书库给一次性 Toast 明示，不再静默回落。倍速（settings.json）、听法/循环/跟读开关（各自 prefs）原本即持久化且服务 onCreate 恢复，本版未动
- 播放位置口径修正（2026-12-05 所有者纠正，并入本版）：只记全局一个「上次关掉软件时停在哪」的位置，**每一章各自的位置记忆整套摘除**——此前在一章中间停过，之后重听一本书连播到这一章、或从篇目页点开这一章，会从中间播起、还得手动拉回第一句。改后：装载起播位置收口为唯一裁决 `LoadStartPolicy`（显式 seek＞冷启恢复存量＞从头），`PlayerService.onPrepared` 普通装载改走裁决；冷启恢复改为显式传入全局 `LastPosition` 并置一次性恢复标记；`Store` 的 tracks.json 不再写/读每曲 `pos`（存量 pos 自此忽略、每章记忆一次性作废），`Track.positionMs` 降为运行时镜像；首页卡片进度/「上次听到」只认全局一份。任何一章除冷启恢复落点外，点开或连播进入一律从第一句开始。`ResumeHarness` 扩 LoadStartPolicy 三路径共 19/19（篇目页点开曾听一半的章→章首、连播进下一章→从头、冷启恢复→全局位置）

### 验收
- 桌面 harness：新增 `tools/pass_end_harness/PassEndHarness` 19/19——中途起播记、末句念注尾巴（注中不记/注后记）、已记后回拖末句防重复、回拖到末句起点之前整句重听记新遍、末句句身中段起播不记章（曲目仍记）、末句句首起播记、拖到结尾残段不记章、无末句数据回落旧口径、快照补记带新门、旧快照仍可补记、多章轨中途起播跨章连记、末章采样未越尾靠播完回调补记、没播完末句切走不记；输出存 `tools/pass_end_harness/harness_output_v1400.txt`。新增 `tools/resume_harness/ResumeHarness` 11/11——`PositionCheckpoint` 节流判定与 `LastPosition.Data` 编解码；输出存 `tools/resume_harness/harness_output_v1400.txt`。既有 `PassHarness` 在新判定下 33/33（其用例走无末句数据的回落口径，行为不变），输出存 `tools/pass_harness/harness_output_v1400.txt`
- 全量回归：PassHarness 33/33；PassEndHarness 19/19；ResumeHarness 11/11；AiPassPlannerHarness 48/48；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；SpeedControlHarness 34/34；SpeedHarness 14/14；PlanHarness 43/43；CompletionHarness 13/13；BookCountHarness 11/11；ChapterStatHarness 38/38；BookCardHarness 60/60；NotesHarness 6/6；HandleHarness 8/8；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯（本版未新增任何账本写入点，基线未动）。ChapterEditHarness 34/36——与 v1.38.0/v1.39.0 条目所记同一既有日期敏感失败（pristine 同值），且本版未触及改数代码路径，与本版无关
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 65 / versionName 1.40.0；APK size 43144510、md5 73c12e002ca2078905e7a7cf19e7657b、sha256 32dc042fb9f18449aac5ce4ae293b6445439908872e84bcaafc9dbfa00584fdc
- 真机未验（如实）：本机无 KVM、安卓模拟器起不来，未声称模拟器或真机验证；最终验收在用户真机——①中途点句起播、播完最后一句：本章今日 +1、整本数字同步更新；②章末窗口三种去向（自动跳章/重读本章/暂停于此）都已记上；③已记章回拖重播末句不重复记、拖到结尾残段不记；④末句带注且开「正文＋注释」：注念完才记；⑤杀进程重开、重启手机重开、划掉后台重开：播放条仍是上次那首、停在上次位置（误差 ≤5 秒），阅读页停在上次那一句；⑥删掉上次曲目后冷启：首页有明示提示
- 发布记录（2026-12-05）：本版已发布。三通道回读：GitHub Release 整件下载回读 size 43144510、md5 73c12e002ca2078905e7a7cf19e7657b 与本地一致；Gitee Release（id 1411121）双附件齐全（update.json 1271 B、shixi-v1400.apk 43144510 B，附件清单回读一致；update.json 内容直下回读 403，同 v1.39.0 行注，附件在位以 API 清单为准）；Drive「_软件 / 时习 APP / 安装文件」已换为本版（弦歌-v1400.apk，file id 1qsrnLtWLfZjWGx26SfGcHCg_pzeFPJDY，size/md5Checksum 回读一致），夹内只留本版

## [1.39.0] - 2026-12-05

发布提交：99c3a1a · 对比：https://github.com/gty3310/shixi/compare/v1.38.0...v1.39.0 · 需求与设计：`docs/ai-chat-bubble/DESIGN.md`，任务清单：`docs/ai-chat-bubble/TASKLIST-V1390.md`

### 新增
- AI 记遍数（气泡本体，v1.40.0 建议消息不在本版）：首页与篇目页右下角新增朱砂圈点悬浮钮（定稿图 `quandian-icon-final.png` 圆形裁切；首页浮在迷你播放条上方、播放条高度变化时跟随让位；阅读页不放）。点开底部升起对话层「记遍数」：说一句读了什么（如「陽貨加两遍」「中庸昨天读了一遍」），云端函数解析成记账操作，先出确认卡（书/篇/日期/动作/现值→落账后，全部由 App 用本地结构化字段拼装，不用模型文案），点「确认记账」才落账、取消整卡作废；落账回执的数值落账后重读账本回显。支持整本/单篇、相对增减、单篇绝对值（改成 N 遍，App 侧按「目标值−现值」换算 delta）、今日/昨日/前天（更早或含糊由函数反问），一句多事同卡同进同退
- 落账纪律：AI 路径只经 `PassCounter`——新增带日期转调入口 `manualAdjustChapter` / `manualStepWholeBookOn`（内部仍是 `ChapterStatsStore.adjustChapterToday`，store 方法本就带 date 参数），旧 `manualAdjustChapterToday` / `manualStepWholeBook` 改为转调、语义不变；`tools/check_single_writer.sh` 绿灯且基线未动（PassCounter 内 `adjustChapterToday` 调用点计数不变）。解析与校验收口为纯逻辑 `AiPassPlanner`（请求组装、响应三态、§3 字段约束双边校验、set→delta 换算、确认卡预览逐篇钳 0 求和），网络收口为 `AiChatClient`（非流式 POST、离线/未配置/未部署/异常五态分开转大白话，无网明示并保留草稿，绝不假装已记）
- 云端函数源码入仓：`supabase/functions/xiange-chat/index.ts`——固定系统提示词、严格 JSON 三态响应、上游强制 `provider.data_collection=deny`、按 IP 限速（默认 10/分、100/天，内存计数 best-effort，硬闸为 OpenRouter 月度上限，注释如实标注）；只读 `OPENROUTER_API_KEY` 一个 Secret，不连数据库、不读 service_role。App 侧只有函数 URL 与 publishable key（访客牌）——key 值不进源码，构建时由 `build-manual.sh` 从 `ai_chat_key.txt`（.gitignore）生成 `AiChatSecrets`（与 StoreSecrets 同办法）；OpenRouter key 只在云端 Secrets
- 对话上下文只存本机最近 10 轮（供「它再加一遍」消指代）、草稿存 reader_prefs 不丢；设置页新增「AI 记遍数」组：开关（默认开，关掉悬浮钮消失）、隐私说明、清空 AI 对话（上下文＋草稿，账本不动）；对话层预留 v1.40.0 建议 chip 容器（本版恒空 GONE）

### 验收
- 桌面 harness：新增 `tools/ai_chat_harness/AiPassPlannerHarness` 48/48——§5 样例表的 App 侧一半（ok 例 ops 与应调 PassCounter 入口/参数逐条对位、set→delta 换算、整本逐篇钳 0 预览、日期下界）＋clarify/unparsable 透传＋19 条非法响应反例（整单 INVALID）＋请求组装（目录/上下文/stickyBookId）；输出存 `tools/ai_chat_harness/harness_output_v1390.txt`
- 全量回归：PassHarness 33/33；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；SpeedControlHarness 34/34；SpeedHarness 14/14；PlanHarness 43/43；CompletionHarness 13/13；BookCountHarness 11/11；ChapterStatHarness 38/38；BookCardHarness 60/60；NotesHarness 6/6；HandleHarness 8/8；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯。ChapterEditHarness 34/36——失败 2 条与 v1.38.0 条目所记为同一既有日期敏感问题（pristine HEAD 同为 34/36），与本版无关
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 64 / versionName 1.39.0；APK size 43140414、md5 4df57cace172e878aac4a7db3963a2c6、sha256 ba1229252f2adda23723c0e5f59ba1ece7191c9bccd672f96ff2b618626b4fd0
- 函数部署状态（如实）：**xiange-chat 尚未部署**。部署需要 Supabase Management API 访问令牌（PAT）：本机无 supabase CLI/令牌，`custom.supabase` 连接器只有 PostgREST 数据通道（实测 keepalive 读 200、通道本身是通的），Drive 旧 PAT 已于 2026-11-25 实测失效；函数端点实测 404（未部署）。因此 §7.2 的 golden 联测未跑——App 侧契约已由 fixture harness 验通，待用户提供新 PAT（或本人在控制台部署）后补部署＋联测，App 不用改。未部署期间 App 内发送会明示「云端服务还没上线」，不假装能记
- 真机未验（如实）：本机无 KVM、安卓模拟器起不来，未声称模拟器或真机验证；最终验收在用户真机——悬浮钮不挡播放条按钮、对话层升起/关闭、确认卡数值与落账回执对账、断网草稿保留、设置关开关钮消失（且须待函数部署后才能验在线解析全程）

- 发布记录（2026-12-05）：本版已发布。云端函数已按内部改名规矩以 **shixi-chat** 部署上线（ACTIVE、verify_jwt=false），golden 联测打新端点 7/7 通过（三态与上次 xiange-chat 结果一致），旧 xiange-chat 已删除；本节上文「云端函数源码入仓」「函数部署状态」两处所记 xiange-chat 与「尚未部署」为开发期旧名与旧状态，以本行为准。三通道回读：GitHub Release 整件下载回读 size 43140414、md5 4df57cace172e878aac4a7db3963a2c6 与本地一致；Gitee Release（id 1411096）双附件齐全（update.json 1237 B、shixi-v1390.apk 43140414 B，附件清单回读一致；update.json 内容直下回读 403，与 v1.38.0 时不同、疑为 Gitee 私有仓下载鉴权变化，附件在位以 API 清单为准）；Drive「_软件 / 时习 APP / 安装文件」已换为本版（弦歌-v1390.apk，file id 1PpM7jv597jas_WY9CgsIqjcX6wSLopsa，size/md5Checksum 回读一致），夹内只留本版

## [1.38.0] - 2026-12-03

发布提交：86389a7 · 对比：https://github.com/gty3310/shixi/compare/v1.37.1...v1.38.0（本版需求由用户 2026-11-29 定稿、2026-12-03 开工，任务清单见 `docs/v1380/TASKLIST.md`）

### 新增
- 三书首页主卡统一（用户定稿）：《大学》《中庸》的首页卡由单曲式改为与《论语》完全同式的可展开组头卡——书名＋「全X节/小节」、右上角整本今日步进器（常显、裸字符 −/＋、无圈无框；整本 + ＝每一节今日 +1，走 `PassCounter.manualStepWholeBook`，数字为分章账派生平均）、整本统计行、本月进度（本月有遍数的节数／总节数，口径与论语一致）、整本阅读/播放钮、「章列表 ›」入口、展开/收起（状态持久化）。展开后逐节成行：节名、今日小标、今日步进器（`manualAdjustChapterToday`，点数字开改数弹框）、该节统计行、阅读钮（落本节首句）、播放钮（播整轨内的本节范围）；收起态只露今日有遍数的节＋提示行，与论语组同式
- 识别与渲染落点（MainActivity）：新增 `chapteredSingleBook` 识别（整书恰一轨＋PlanBooks 分章口径＋内容包章数一致，四条全合才算，大学 12 节/中庸 24 节命中）、`buildBookHeader`、`buildBookChapterRow`；整本/节行统计直接复用 v1.37.1 的 `ChapterStatLine`＋`orderedCardStatKeys`＋`BookCountFormat.wholeBook`，未写第二套派生或拼串；节行播放/整本播放镜像篇目页 ChapterListActivity 的章范围播放路径（ACTION_PLAY_CHAPTER＋scaleFor），记账仍由播放服务的分章监测与 PassCounter 唯一入口承担，本版未新增任何记账写入点

### 改进
- 大学/中庸原单曲卡退场：带圈的点开式步进器（todayRow 的 −/＋）、读 records 老账的统计行、卡上「章」钮与删除/设置钮随单曲卡一并消失（与论语组头一致，本就无删除/设置入口；整本删书仍走书库入口）。其他非分组单曲书（自加音频等）行为不变；数据层不动（分章账 v1.37.0 已存在，无迁移）
- 单位词口径明示：本版首页主卡内中庸称「小节」（用户定稿口径，计数/本月进度/提示行/节行题一致）；篇目页等既有页面仍用 PlanBooks 的「节」，PlanBooks 本版未动，避免计划页连带变更——两处称呼不同指同一事物，待用户裁定是否全 App 对齐

### 验收
- 桌面 harness：新增 `tools/bookcard_harness/BookCardHarness` 60/60——合成大学 12 节/中庸 24 节分章账逐日数据，断言整本今日＝Σ各节今日且 wholeBook 折算手算对值（含中庸 Σ30/24→1.3 的 HALF_UP 边界）、整本八档派生＝逐节派生再求和、节行派生与篇目页 chapterToday/chapterTotal 直算同源同值、本月进度口径与 month 派生一致、勾选 {昨日,本周,总计} 时整本行与节行只显三项且数值来自分章账
- 全量回归：PassHarness 33/33；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；SpeedControlHarness 34/34；SpeedHarness 14/14；PlanHarness 43/43；CompletionHarness 13/13；BookCountHarness 11/11；NotesHarness 6/6；HandleHarness 8/8；UpdateHarness 62/62；V1370Harness 24/24；ChapterStatHarness 38/38；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯。ChapterEditHarness 34/36——失败 2 条（本周档/上周档）为既有日期敏感问题：其合成周数据锚在固定「今日」假设上、随日历漂移；已在未含本版改动的 pristine HEAD 树复跑，同为 34/36，与本版无关（同窗口的 ChapterStatHarness 以固定今日锚定、38/38 全过）
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 63 / versionName 1.38.0；APK size 43062431、md5 6798f4713d0ff376c6c0166b58027a48、sha256 531b1a1de008910abbc9bc409593e5f664d72fc207c888cd638f687b9764f92e
- 真机未验（如实）：本机无 KVM、安卓模拟器起不来，未声称模拟器或真机验证；最终验收在用户真机——大学/中庸主卡与论语同式（步进器无圈、整本 ± 各节齐动、统计与篇目页逐节对数、展开逐节成行、节行播放只播本节且落点正确、阅读落本节首句、中庸单位词为小节）
- 通道回读：GitHub 已推送 main（86389a7）与 tag v1.38.0、Release（「弦歌 v1.38.0」）已建，整件下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同（976 B）；出货 APK size 43062431、md5 6798f4713d0ff376c6c0166b58027a48、sha256 531b1a1de008910abbc9bc409593e5f664d72fc207c888cd638f687b9764f92e（发版前复算与开发值一致）；Drive「安装文件」弦歌-v1380.apk（file/d/19grIFbbJ9YVAYxtIIU_2IXbg2xIzivSr）回读 size/md5 一致，v1.37.1 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1402378）已建、update.json 已传（976 B，附件清单 size 级一致，私有仓直链内容回读 403 系既有现象），**APK 附件本次一次上传成功**（201，附件清单 size 43062431 一致）；此前仅剩的旧欠账 v1.27.0、v1.28.0、v1.29.0 三版 APK 附件同日全部补传成功（各版条目已各补更正行），Gitee 附件积压自此全部清零

## [1.37.1] - 2026-11-29

发布提交：058d638· 对比：https://github.com/gty3310/shixi/compare/v1.37.0...v1.37.1

### 修复
- 首页每篇行的统计行与篇目页对不上账（用户真机实报）：篇行下方的昨日/本周/上周/本月/总计读的是老账（records），而「今日」步进器和手动改数只写分章账（chapter_stats）——在首页把某篇今日点到 5 遍，本周、总计纹丝不动，甚至出现今日比总计还多。根子是两本账各记各的、展示面各读各的（遍数重构「展示改派生」未收口的一块）。修法不是给老账补写（那是延续双账），而是首页篇行六档全部改由分章账派生、与篇目页同账同源：窗口派生收口为纯逻辑 `ChapterStatLine`（窗口边界与老账口径逐一对齐：周一起、月 1 日起），篇行只负责取数拼串。自此在首页手动改某篇今日，本周/本月/总计随之增减；个别篇的总计等数字可能较旧显示跳变，那是旧账此前漏记手动遍数所致，新数与篇目页一致为准。同一展示面顺手收口两处同病：篇行标题旁的「今日」小标、收起态「只露今天读过的篇」的筛选，此前也读老账——只有手动遍数时小标不亮、篇会被误藏，现同改分章账判定。单曲整本书（大学/中庸的整本卡）与对不上分章账的分组仍走老账，不受影响；自动记账的双写现状不动（老账退役是重构后续阶段）
- 统计时段勾选对分章账统计行不生效（同版追加，用户提出）：设置里勾选的统计时段（如只勾昨日/本周/总计）此前只有单曲卡照办，《论语》组头统计行硬编码六档全显、篇目页整本统计行同样硬编码。现凡分章账口径的统计行（首页组头、首页每篇行、篇目页整本行）与单曲卡同一规则：勾几个显示几个、顺序一致；勾选读取收口为 `MainActivity.orderedCardStatKeys` 一处、标签收口为 `ChapterStatLine.label` 一处、窗口派生仍是同一 `ChapterStatLine.count`，数值继续走分章账（整本行经整本逐日数派生再 ÷篇数折算）。「今日」在不在统计行内完全镜像单曲卡：没勾就不显示（组头与篇行的今日步进器是另一处固定显示，不受勾选影响）；篇目页每篇行本就没有时段统计行（只有「已读 N 遍」与时长/上次日期），无此问题

### 改进
- 首页顶栏四个按钮（添加书籍/帮助/设置/复制群消息）字号与内距调小一档（14sp→12.5sp、高 40dp→36dp），左上「弦歌」二字不再被挤成竖排两行、横排一行显示；四钮功能与点击区不变，标题限一行，窄屏不重叠、日期行不受影响

### 验收
- 桌面 harness：新增 `tools/chapterstat_harness/ChapterStatHarness` 38/38——合成的分章账逐日数据（自动 a 与手动 m 两路、跨日/跨周/跨月）喂派生函数，断言八档手算对值、手动今日 +4 后本周/本月/总计同增而昨日/前日/上周/上月不变、与逐日直算（篇目页 chapterToday/chapterTotal 口径）同源同值、周界、以及勾选拼串（仅勾昨日/本周/总计时统计行只含此三项且数值来自分章账派生）与整本适配派生
- 全量回归：PassHarness 33/33；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；SpeedControlHarness 34/34；SpeedHarness 14/14；PlanHarness 43/43；CompletionHarness 13/13；BookCountHarness 11/11；ChapterEditHarness 36/36；NotesHarness 6/6；HandleHarness 8/8；UpdateHarness 62/62；V1370Harness 24/24；reader_note（node）20/20；`tools/check_single_writer.sh` 绿灯（本版未新增任何记账写入点，只改展示派生）
- 构建与包身份：`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 62 / versionName 1.37.1（校验值见发版回填）
- 通道回读：GitHub 已推送 main（058d638）与 tag v1.37.1、Release（「弦歌 v1.37.1」）已建，整件下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同（1,129 B）；出货 APK size 43058335、md5 9d13bb386924fb2e34d4c1f3d0fa280e、sha256 59f5045ee245056f28078af5dbca04e869d15eeebad5d030b4dec308eef70e2f（发版前复算与开发值一致）；Drive「安装文件」弦歌-v1371.apk（file/d/1hM6anboviXXJqqHQJHMSc_8roWpoanim）回读 size/md5 一致，v1.37.0 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1381890）已建、update.json 已传（1,129 B，附件清单 size 级一致，私有仓直链内容回读 403 系既有现象），**APK 附件本次一次上传成功**（201，附件清单 size 43058335 一致）；此前欠账的 v1.37.0、v1.36.0、v1.34.0、v1.33.0 四版 APK 附件同日全部补传成功（各版条目已各补更正行），Gitee 双源自此齐全
- 真机未验（如实）：本版为 bug 修复版，本机无 KVM、安卓模拟器起不来，未声称模拟器或真机验证；最终验收在用户真机——首页篇行点 +/− 改今日后看本周/本月/总计随动、与篇目页逐篇对数；改设置勾选后看组头/篇行/篇目页整本行只显勾选项；顶栏「弦歌」横排

## [1.37.0] - 2026-11-29

发布提交：73034c7 · 对比：https://github.com/gty3310/shixi/compare/v1.36.0...v1.37.0 · 标签 v1.37.0（本版七件由用户 2026-11-28/29 逐条提出并定稿版式，任务清单见 `docs/v1370/TASKLIST.md`）

### 新增
- 阅读页多句连选标色：长按拖选可一次选多句，选区按整句吸附（拖到的首尾句整句纳入），点颜色后范围内每一句一起上该色；新选区颜色覆盖与之重叠的旧标记（被覆盖到的句子整句改色）。笔记仍按原口径挂选区首句，单句内选区与点句标色行为不变。实现：reader.html 监听系统选区回溯句界上报，ReaderActivity 范围面板逐句写入既有 per-sentence 标记存储，纯逻辑 `MarkRange` 定吸附/覆盖口径
- 阅读页自动跟随翻章：听读跨章/跨篇时若阅读页开着，本章最后一句念完先停在章尾，出约 1.5 秒小弹框「本章阅读完毕，正在跳转下一章」，框内可点「重读本章」（回本章首重播）或「暂停于此」（停住不跳）；不点则自动载入下一章/下一篇并定位首句。整书循环在末篇回绕第一篇时同样走弹框；单章循环不弹（本就回绕）；跨书接播不弹。跟读跨篇同样跟随。实现：PlayerService 立「章界推进门」单一拦截层（chapterStep 章界、navigateAfterTrackEnd、finishFollowPass 三处去向统一先进门存 pending），记账一律在进门前按原口径完成、本门只押后去向不碰账；念注在章界有注到点时优先念注、本门让行该次
- 恢复上次位置：持久化上次所在曲目/书/篇、阅读页停在哪一句、播放进度（`LastPosition`，走 SharedPreferences 单串、编解码纯逻辑）。冷启动主页自动展开上次书组并滚到上次那一篇；进阅读页定位到上次那一句；播放待播定位沿用 per-track positionMs 老口径、不自动出声。落盘点：阅读页当前句变化与退出、播放服务暂停与切曲

### 改进
- 首页/书页遍数步进器（版式经用户看示意稿三稿定稿）：每篇行原「今日 X 遍」chip 改为「今日 − N + 遍」——−/+ 是纯字形（无按钮框无底色、点按区放大），点按 ±1 改该篇今日遍数，点数字本身仍开原改数弹框。整本主卡：左上书名＋「全书X篇」，右上角放整本「今日 − N + 遍」步进器（整本 + ＝每一篇今日 +1、− ＝每一篇 −1、单篇下限 0；数字仍为分章账派生平均 Σ÷篇数 HALF_UP 一位小数）；原今日大字行撤销（数字已并入步进器）；统计行补「昨日」成六档（今日/昨日/本周/上周/本月/总计，与每篇行同式、全由分章账派生）；主卡内加整本「阅读」「播放」钮（播放＝整本顺序播），展开/收起沿用原组头开关。章列表页同式：整本 −/＋ 由 pill 改字形、篇行步进器取代原「补记 +1 遍」与 pill −/＋、页顶加整本统计行与整本阅读/播放/展开收起
- 手动改数收口（红线一的既定路线）：主页改数弹框、章列表页全部手动写入点迁入 `PassCounter` 手动入口（`manualAdjustChapterToday` / `manualStepWholeBook`），分章账写入点自此只剩 PassCounter 一处；`tools/check_single_writer.sh` 基线经人工逐条复核后重生成（ChapterListActivity 与 MainActivity 的 adjustChapterToday/addManual 写入点归零，PassCounter 新增 adjustChapterToday×2），检查绿灯
- 倍速自定义滑杆上限 3.0× → 5.0×：预设档不变（0.75/1.0/1.25/1.5/2.0/3.0＋自定义钮），`SpeedControl.SLIDER_STEPS` 改由范围推导（90 格）；已存 customSpeed（≤3.0）原样兼容

### 修复
- 复制选段带拼音：阅读页复制走 WebView 系统选区，ruby 的拼音层被一并带进剪贴板。改为 copy 事件拦截——克隆选区、删拼音层（rt）与注释块（.ntb）后只把正文汉字与标点写入剪贴板，并经 Bridge.copyText 由原生 ClipboardManager 兜底同内容；选区显示与标色不受影响
- 播放按钮在念注/跟读停顿期间乱翻态：念注时正文播放器被暂停、跟读句间停顿同理，UI 各处直读正文播放器态 `playing` 必然翻成待播样（用户实报「自作主张」）。在 PlayerService 立会话级播放状态 `isSessionPlaying()` 单一出处（正文在播 ∨ 念注在途且触发时在播 ∨ 跟读 gap 中且未被用户暂停），阅读页底栏、主页播放条/篇行/卡片、悬浮窗图标、MediaSession 全部改读它；`toggle()` 改按会话态分流（念注中点钮＝整体停、走既有 pause 的 cancelNoteCue 语义，正文/注释/跟读计时一并停）。跟随边沿判定仍读原始 playing（口径不动）；音频焦点被抢的真暂停走 pausePlayer、会话态自然为假照常翻暂停、焦点回来照常续播（pausedByFocusLoss 不变）

### 验收
- 桌面 harness 全量：check_single_writer 绿灯（新基线）；PassHarness 33/33；NoteCueHarness 49/49；NoteCueSliceHarness 108/108；SpeedControlHarness 34/34（已更新 5.0 口径并补边界用例）；SpeedHarness 14/14；PlanHarness 43/43；CompletionHarness 13/13；BookCountHarness 11/11；ChapterEditHarness 36/36；NotesHarness 6/6；HandleHarness 8/8；UpdateHarness 62/62；reader_note（node）20/20；新 V1370Harness 24/24（MarkRange 吸附/覆盖、stepAll 整本步进下限、LastPosition 编解码往返与坏串）。recite 的 JudgeHarness 需外部 TSV 数据文件（仓内无夹具）未跑，与本版改动无关
- 构建与包身份：发布前在本机正式环境重跑 `tools/check_single_writer.sh` 绿灯、`bash build-manual.sh` 全量通过，aapt badging 实测 versionCode 61 / versionName 1.37.0；出货 APK size 43054239、md5 ad4355e6ec6a44feb161e58289184a8f、sha256 e77395ea87351cad8d1bca70800068d5377a02fb00e65d52921f048fe2931136（构建非确定性，与开发阶段 HEAD 重构建的 md5 不同、size 不变）
- 通道回读：GitHub 已推送 main（73034c7）与 tag v1.37.0、Release（「弦歌 v1.37.0」）已建，整件下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同（1,941 B）；Drive「安装文件」弦歌-v1370.apk（file/d/1dyVilBWMulKYS0JtCJ7XMn1jBZbr85e5）回读 size/md5 一致，v1.36.0 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1381790）已建、update.json 已传（1,941 B，附件清单 size 级一致，私有仓直链内容回读 403 系既有现象），但 **APK 附件两次上传均在发送后等响应时被服务端断开**（RemoteDisconnected，分别约 5.4 分钟、约 4.7 分钟；其后复查附件清单只有 update.json），附件未落盘、该通道未完成——App 更新走 GitHub 兜底不受影响，Gitee 附件（本版及 v1.33.0/v1.34.0/v1.36.0 三版）待换时段补传
- 更正（2026-11-29）：上行所记 Gitee APK 附件未落盘一事已了结——随 v1.37.1 发版补传成功（201，附件清单 size 级核对一致），本版 Gitee Release 双附件（update.json＋APK）齐全
- 真机未验（如实）：多句选区手感与系统选区菜单共存、复制纯净度、5.0× 滑杆手感、冷启动恢复滚动落点、步进器点按手感、章末弹框时机与 1.5 秒时长、念注/跟读时两处播放钮不翻态——均待用户装机验收。本机无 KVM、安卓模拟器起不来，本版为功能版（非修 bug 版）按规矩以代码复核＋harness＋构建校验交付

## [1.36.0] - 2026-11-28

发布提交：0af06b7 · 合并提交 0a49a48（PR #1，与 v1.35.0 合并发布）· 对比：https://github.com/gty3310/shixi/compare/v1.34.0...v1.36.0 · 标签 v1.36.0

### 修复
- 正文＋注释时，同一段注释有时会被念两遍（用户实报；v1.34.0 修的是「第二篇起不念」和「息屏没声」，没有碰「念过没有」这件事）。根因有两处，都是「这一条注现在处于什么状态」没有唯一状态机：① 前导每 50ms 轮询一次，播放器要等准备好才把状态改成「正在念」，准备稍慢就会把已经建好的播放器拆掉再新建一个，同一条音频从头再放；② 「念过没有」只靠一个按当前位置重算的指针，而触发比句末提前几十毫秒，念完接回正文时位置仍在触发点前面，任何一次按位置重定（进度抖动、改速回原位、触发表重建）都会把刚念完的那条又当成没念过。v1.31 引入念注时这两处就在，v1.34 让注在息屏时也能念完，重复才更容易被听到
- `NoteCueTracker` 改为这一遍的唯一状态：待发 → 前导 → 正在念 → 已念过。进入前导只成功一次；播放器 `claimPlayer` 只放行一次，轮询不得再造第二个。已开口的注保持已念过，落点只比触发点早一点点时不重开；用户把进度拖回触发点之前一段（超过 400ms，盖过提前量和进度抖动），或单章循环回到章首，才重新待发。记遍路径（PassMonitor / PassCounter，先记账再决定下一首）未改

### 验收
- 桌面 harness：`tools/notecue_harness/NoteCueHarness` 49 项全过（原 34 项＋同一条不重念 15 项：提前触发后接回正文、落点重定在暂停位置、改速抖动、播放器只建一次、轨尾补最后一条、回到章首才全部重发）。输出存 `tools/notecue_harness/harness_output_v1360.txt`
- 记遍回归：`tools/pass_harness/PassHarness` 33 项仍全过；`tools/check_single_writer.sh` 绿灯（本版未新增记账写入点）
- 全量编译：`build-manual.sh`（JDK 17）通过，aapt badging 为 versionCode 60 / versionName 1.36.0。本环境预置音频与识读原生库仍缺，调试包不能拿去覆盖手机上的正式版。真机未跑：同一段注在 1.5 倍、改速、切到阅读页再回来、单章循环各听一遍，不应连着念两遍；拖回该句开头应再念一遍
- 正式构建与包身份：合并后在本机正式环境（预置音频与识读库齐全，PR 环境的调试包未使用）复跑 PassHarness 33/33、NoteCueHarness 49/49、tools/check_single_writer.sh 绿灯；bash build-manual.sh 全量通过，aapt badging 实测 versionCode 60 / versionName 1.36.0。APK size 43046047、md5 5dd45e2de84719c67cbc6e9a4c093284、sha256 e2236d65f66f71fe03c031c20c06d359cb9b0c9bda7167c2888c278af8a10cc2
- 通道回读：GitHub 已推送 tag v1.36.0、Release（「弦歌 v1.36.0」）已建，整件下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同；Drive「安装文件」弦歌-v1360.apk（file/d/1UUUH80VwvfgfrHcBDoON_Q54vUDQ--lZ）回读 size/md5 一致，v1.34.0 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1379467）已建、update.json 已传（1,308 B，附件清单 size 级一致，私有仓直链内容回读 403 系既有现象），但 **APK 附件两次上传均在发送途中被服务端断开**（ssl.SSLEOFError，分别约 5.5 分钟、约 5.2 分钟；其后复查附件清单只有 update.json），附件未落盘、该通道未完成——App 更新走 GitHub 兜底不受影响，Gitee 附件待换时段补传
- 更正（2026-11-29）：上行所记 Gitee APK 附件未落盘一事已了结——随 v1.37.1 发版补传成功（201，附件清单 size 级核对一致），本版 Gitee Release 双附件（update.json＋APK）齐全

## [1.35.0] - 2026-11-28

发布提交：3b8be37 · 随 v1.36.0 合并发布（合并提交 0a49a48，PR #1）· 标签 v1.36.0

### 修复
- 按章听读漏记遍数（用户 2026-11-28 真机实报：当天至少听了《论语》11 篇，只有几篇「今日」记上了数；《大学》《中庸》整本听则正常）。根因不是某一次界面切换，而是「这一遍听完了没有」没有唯一的判定：章采样（250ms 看位置有没有越过章尾）、整轨播完回调、跟读收尾，三处各写各的账；播完回调从 v1.31 起还会连同记账一起被念注押后，用户在空档里暂停、切章或进程被杀，这笔就丢。论语每篇是单独一条音频，章尾几乎贴着音频结尾，采样经常越不过去，只能靠那次会被打断的回调，所以按篇听特别容易漏；大学、中庸的章界在一条长音频中间，采样跨得过，整本听就看不出问题。v1.20.7 只统一了「播完去哪」、v1.21.0 加上了采样越界、v1.26.0 修了整书循环却写明计数路径不动，三次都没把判定收成一处
- 记账收成播放服务里的一件事。新增纯逻辑 `PassMonitor`：从章身听进来之后，位置到达章尾、整条音频自然结束、或已经听进章尾区（章尾前约 0.5–2 秒）就切走，都是同一遍，只报一次；拖到章尾才开始播的不记。`PassCounter` 是唯一写入入口，同一遍的 dedupKey 只落一次，同时写入原有的曲目账和分章账（屏幕仍读这两本账，历史数字不迁移、不改写）。念注、循环、切章只决定接下来播什么，不能撤掉已经记下的一遍。进程死在章尾区时，现场记在 `pass_session.json`（不是第三本账），下次打开应用补记一次；补记过的那一章若还停在章尾，续播剩下的一两秒不再记。跟读收尾与普通播完走同一笔；阅读页「已读到末尾」也改走这个入口，论语一篇会同时记上篇的「今日」

### 验收
- 桌面 harness：`tools/pass_harness/PassHarness` 33 项全过，覆盖章尾贴着音频结尾、播完回调重复送达、念注取消不撤账、听进章尾就切走、听到一半切走不记、拖到结尾只记曲目不记章、整本两章加一条曲目、单章循环两圈、暂停后续播、1.5 倍速采样间隔、改速假跳跃、进程死在章尾后续播不重记、死在章身不补记、跟读与播完不双记、两篇键不冲突、章尾缝小于一跳采样。输出存 `tools/pass_harness/harness_output_v1350.txt`。旧的 `PlanHarness` 43 项与 `CompletionHarness` 13 项仍绿
- `tools/check_single_writer.sh` 绿灯：自动记账从 `PlayerService`（increment×3、addAuto×1）和 `ReaderActivity`（increment×1）收进 `PassCounter`（各 1 处）；手动改数的写入点不动。基线已按复核后的清单更新
- 编译：`javac` 全量通过（JDK 17）。`build-manual.sh` 打出 debug APK，aapt badging 为 versionCode 59 / versionName 1.35.0，dex 内有 `PassMonitor`、`PassCounter`、`pass_session.json`、`pass_events.json`。本环境没有入库的预置音频（`res/raw/*.mp3` 被 gitignore）和识读原生库，所以这只是编译证明，不是能装到手机上替换正式版的包。模拟器本环境起不来。听感、息屏补记、主页数字刷新待真机
- 发布：上条所记调试包仅为 PR 环境的编译证明；实际出货包为本机正式环境构建的 v1.36.0 合并发布包（构建与通道回读见 [1.36.0] 条目），本修复随该包一并发货

## [1.34.0] - 2026-11-27

发布提交：3a67063 · 对比：https://github.com/gty3310/shixi/compare/v1.33.0...v1.34.0 · 标签 v1.34.0

### 修复
- 念注缺陷 1（v1.31 引入，用户 2026-11-27 真机实报）：《论语》正文＋注释模式下只有第一篇念注、第二篇起全灭。根因＝下标空间错位：NoteRef.startFlat/endFlat 是整本书拉平坐标（ContentRepo.attachNotes 在整本上标定），而《论语》取书按篇切片、篇内下标 0 起（bookForTrack），NoteCuePlan.build 拿篇内下标与全书坐标比对，只有偏移为 0 的第一篇能建出 cue。系统性修法（路线①：边界单一契约）：NoteCuePlan 类头立「空间契约」——本类全部下标同属入参列表自身空间；新增唯一重定基入口 NoteCuePlan.rebase（无交集返回 null、部分交叠夹紧）；ContentRepo.Book 新增 flatBase 字段（整本恒 0、论语单篇＝篇前句数之和，bookForTrack 切片时唯一标定）；PlayerService.ensureNoteCues 的 refIn 适配改为委托 rebase（base/size 取自 Book），全仓再无第二处下标平移。《大学》《中庸》不切片、flatBase 恒 0，行为不变（harness 逐节断言含此项）
- 念注缺陷 2（同日实报）：息屏/切后台时注释不出声（正文照常）。根因＝注释链无唤醒锁纪律：正文 mp 经 configurePlayer 设 setWakeMode(PARTIAL_WAKE_LOCK)，noteMp 此前独缺；且念注在途窗口（前导 600ms 起、最长 20s）里正文被 pausePlayer 暂停放锁、noteMp 尚未创建，存在无锁真空期，状态机时钟 uptimeMillis 随 CPU 休眠冻结、注被无限押后。修法：noteMp 改走 configurePlayer 与正文同纪律（唤醒模式＋音频属性逐项相同）；服务层另持专用 WakeLock（songdu:noteCue）罩住整条在途窗口——startNoteCue（唯一入口）在暂停正文之前取得，concludeNote／cancelNoteCue（唯二出口，noteState 全部赋值点已逐一核对）释放，前导/念诵/押后待念全程无真空；acquire 带 10 分钟硬上限防漏放电

### 验收
- 缺陷 1 硬验证（真实数据桌面 harness，先复现→后修复→再复跑）：新增 tools/notecue_harness/NoteCueSliceHarness，数据制备镜像 ContentRepo.load＋attachNotes、被测本体为 NoteCuePlan.build/rebase。修复前基线（legacy 模式＝v1.33 适配）：10 过 98 败，论语导读逐篇实建 [16,0,0,…,0]（期望 [16,24,26,26,27,28,37,21,30,18,25,24,30,47,41,14,26,11,25,3]，整本 499 条），输出存 harness_output_v1340_prefix_baseline.txt；修复后（fixed 模式）：108 过 0 败——三书全部版本逐篇（节）断言切片建表与整本建表按篇归属的条数与注块键序列完全一致，输出存 harness_output_v1340.txt；既有 NoteCueHarness 框架回归 34/34，输出存 harness_output_v1340_regression.txt
- 缺陷 2 仅代码层确认、**待真机息屏验证**：锁纪律处置与真空期核查见上；本 VM 无 KVM、安卓模拟器起不来，本版未过模拟器——按修 bug 规矩如实标注，不称已验证修复。真机待验：息屏/切后台时注照常念完并接回正文、前导期息屏不冻住、连续多条注锁无泄漏（10 分钟硬上限兜底）
- 构建与包身份：bash build-manual.sh 全量通过；aapt badging 实测 versionCode 58 / versionName 1.34.0；dex 内实查 rebase、songdu:noteCue 在位。APK size 43037855、md5 a7adcd748829ba2e79758be354524e6c、sha256 c7044187b3fbc871cf5db7a4d039c9729502ff6af28aebbce730f08b07ca277d；tools/check_single_writer.sh 绿灯（未触碰遍数记账）
- 通道回读：GitHub 已推送 main 与 tag v1.34.0、Release（「弦歌 v1.34.0」）已建，整件下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同；Drive「安装文件」弦歌-v1340.apk（file/d/1IuZbi2jgGUUomE2Luk_jFFL9tI397dXY）回读 size/md5 一致，v1.33.0 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1377040）已建、update.json 已传（1,090 B，附件清单 size 级一致，私有仓直链内容回读 403 系既有现象），但 **APK 附件两次上传均被服务端断开**（一次发送途中 SSL EOF、一次整件发完等响应时 RemoteDisconnected），附件未落盘、该通道未完成——App 更新走 GitHub 兜底不受影响，Gitee 附件待换时段补传
- 更正（2026-11-29）：上行所记 Gitee APK 附件未落盘一事已了结——随 v1.37.1 发版补传成功（201，附件清单 size 级核对一致），本版 Gitee Release 双附件（update.json＋APK）齐全

## [1.33.0] - 2026-11-27

发布提交：7450247 · 对比：https://github.com/gty3310/shixi/compare/v1.32.0...v1.33.0 · 标签 v1.33.0

### 新增
- 自定义倍速滑杆（用户 2026-11-26 亲定并冻结状态表，本版逐条照表实现）：倍速排去掉 4.0× 预设、末位换「自定义」钮；点开就地展开滑杆，范围 0.5–3.0×、步进 0.05、带 −/＋ 微调钮（每点 ±0.05）、整档微吸附、拖动即时生效、松手后 3 秒无操作自动收起（拖动中不计时，从最后一次触碰/微调起算）。按钮三态：未设过显示「自定义」；自定义生效中显示数值本身（如 1.35×）＋选中态；改用预设后变回「自定义」但已设数值保留。滑杆展开起点＝当前生效速度；「↺ 回到上次自定义值」小钮仅当已存自定义值且与当前速度不同时显示。拖值恰等于某预设档按自定义算——亮钮只认来源标记 Store.speedCustom、不认数值，绝不双亮。切篇/切书/锁屏回来（宿主 onPause/切页）滑杆一律收起。自定义值与来源标记随 settings.json 持久化（新键 customSpeed/speedCustom），关机重开还在。不显示任何字/分换算数字；本版不做语速归一化
- 实现收口：新增纯逻辑 SpeedControl（预设/范围/量化/吸附/格式单一出处）＋共用视图 SpeedPanelView，主页播放条与阅读页播放条同一实现同一口径；阅读页旧「点速度钮轮换下一档」cycleSpeed 废除，改点速度数字展开/收起同一面板。旧两处 SPEEDS/SPEED_LABELS 双份常量删除。拖动预览走新增 PlayerService.applySpeedLive（只改播放参数与现行值、不落盘、不走改速内部重启，防逐格重启抖动），松手定版走既有 setSpeed（落盘＋v1.20.2 内部重启的干净改速）

### 改进
- 跟读说明改浮层（提交 7ef9314，本版一并发布）：阅读页底部常驻的跟读说明行与跟读调试读数行删除；点开「跟读」开关时说明以悬浮气泡显示 3 秒自动消失（showFollowHintBubble），底部不再常驻占位

### 验收
- 桌面 harness：tools/speed_harness 新增 SpeedControlHarness 28 项全过（预设 6 档且无 4.0、量化网格、微吸附半步界、进度 0..50 单调步长 0.05 与往返一致、格式去尾零），旧 SpeedHarness（v1.20.2 改速重启/FollowGate）14 项回归全过，输出存 tools/speed_harness/harness_output_v1330.txt；tools/check_single_writer.sh 绿灯（本版未触碰记账写入点）
- 构建与包身份：bash build-manual.sh 全量通过；aapt badging 实测 versionCode 57 / versionName 1.33.0；dex 内实查 SpeedPanelView、SpeedControl、applySpeedLive、customSpeed/speedCustom 与「↺ 回到上次自定义值」文案在位。APK size 43033759、md5 2de65934140290160b0d84953a381467、sha256 4ecfc9d8158d715f7cb362bf1b2fbf85aea10d00d3c0511cd8579d570c03ffa0
- 行为层未验：本版为新功能、非修 bug，按规矩未过模拟器（本 VM 无 KVM）；面板状态机属 Android 视图层，靠逐条对照冻结状态表的代码复核自证，无桌面 harness 覆盖。真机待验：拖动手感与音质（拖动中直改参数可能有轻微毛刺、松手定版后走内部重启恢复干净）、3 秒自动收起计时、阅读页面板展开占位、自定义值重启保留
- 通道回读（终局）：GitHub 已推送 main 与 tag v1.33.0、Release 已建，整件下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同；Drive「安装文件」弦歌-v1330.apk 回读 size/md5 一致（其后于 v1.34.0 发版时移入回收站，夹内只留最新版）；Gitee 发行仓 Release（id 1376753）已建、update.json 已传（984 B，size 级一致），但 **APK 附件当晚三次上传均被服务端断开、其后随 v1.34.0 发版再试亦未成，附件至今缺失**、该通道未完成——App 更新走 GitHub 兜底不受影响
- 更正（2026-11-29）：上行所记 Gitee APK 附件未落盘一事已了结——随 v1.37.1 发版补传成功（201，附件清单 size 级核对一致），本版 Gitee Release 双附件（update.json＋APK）齐全

## [1.32.0] - 2026-11-26

发布提交：8e8eda3 · 对比：https://github.com/gty3310/shixi/compare/v1.31.0...v1.32.0 · 标签 v1.32.0

### 改进
- 更新下载显示百分比进度（用户亲定）：前台点「更新」的下载框与后台自动下载通知同口径呈现——百分比数字＋进度条＋已下载/总量（MB）实时刷新。百分比收口为纯函数 UpdateLogic.downloadPercent（App 与 harness 共用同一实现）：以更新清单 update.json 的 size 为总量；总量未知（清单无 size 且连接无总长）返回 -1，呈现层改显「已下载 X MB」、进度条走不确定态，绝不摆假百分比。下满后收尾必报一次真实终点（已知总量即 100%），随后走原有 size＋sha256 校验与调起安装，行为与旧版一致
- 总量口径修正：清单没给 size 时，仅整件源可采信该连接的 Content-Length 作总量；分片源不再拿单片长度冒充整件总量（旧行为会在第一片下完时假报 100%）。分片累计 done 跨片连续、百分比按整件总量算
- 换源如实重置：某源失败（网络/HTTP/IO/校验）自动换兜底源时，进度经既有 (0,0,·) 信号回到起点，弹框与通知均标明「换一个来源重试」，不倒退乱跳、不卡在某个数；通知侧四态文案分明（初始「准备下载…」/换源/未知总量只报 MB/已知总量百分比）。回调节流：已知总量按百分比变化才刷（约 101 次/件），未知总量按 256KB 台阶刷，不再逐 16KB 块刷 UI/通知
- 只动更新下载呈现这一处：念注音频包下载（TtsPackStore 自带进度）与更新判定/校验/就绪件/安装流程一字未动

### 验收
- 桌面 harness：tools/update_harness 62 项全过（原更新逻辑 53 项＋新增百分比 9 项：0/半量/取整不四舍五入/下满 100/超量夹 100/总量 -1 与 0 均判未知/done<=0 归 0/按 16KB 分块遍历 43MB 文件百分比单调不减且末值恰 100），输出存 tools/update_harness/harness_output_v1320.txt；另以演算复核节流规则：已知总量全程 102 次回调（0→100 单调、末次恰 100），未知总量 166 次回调且全程 -1
- 构建与包身份：bash build-manual.sh 全量通过；aapt badging 实测 versionCode 56 / versionName 1.32.0；dex 内实查 downloadPercent、WhatsNew 新文案与「已下载」串在位。APK size 43029663（与 v1.31.0 同字节数纯属巧合，md5 完全不同）、md5 5021da55ec629454edbf17a78b0e22a5、sha256 18ca6536f975c1ee09e9b39918eb44832851a09248bf418426b99b1bf2b182b6
- 通道回读：GitHub Release v1.32.0 下载回读 APK md5/sha256 与本地逐字一致、update.json 逐字节相同；Drive「安装文件」弦歌-v1320.apk（file/d/1Zz2ZsgdbMgqX240w7K8ahUxOTXx3lWlw）回读 size/md5 一致、旧版 v1.31 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1370864）已建，update.json（894 B）与 APK 整件（43,029,663 B）本次均一次上传成功、附件清单回读 size 一致（私有仓附件直链内容回读 403 系既有现象，与 v1.30/v1.31 同口径以 size 级核对，App 更新走 GitHub 兜底不受影响）
- 行为层未验：本版为新功能、非修 bug，按规矩未过模拟器（本 VM 无 KVM）；真机待验：下载框百分比刷新与不确定态呈现、后台通知四态文案与进度条、换源重置实况、通知权限未授时后台下载的可见性

## [1.31.0] - 2026-11-26

发布提交：e989a6c · 对比：https://github.com/gty3310/shixi/compare/v1.30.0...v1.31.0 · 标签 v1.31.0

### 新增
- 听法「正文＋注释」（念注）：阅读页底部第二行新增「念注」钮（与注释钮同款朱砂 pill 呈现；设置页「阅读」段可显隐，隐藏前先关听法防困死），听法二选一持久化于 reader_prefs/listenNotes、默认关（只听正文＝旧行为）。开启后：正文逐句播，播到带注句（注块末句，与阅读页「只显一次」同口径）句末暂停正文，前导 600ms 停顿区分正文与注，随后念该注全文，念完自动续播；触发口径与阅读页 displayNote 完全一致——选定注释版本优先、缺则按直解→集注→耕夫→导读回退，注块的实际版本决定取哪个包。覆盖三本书全部注释版本（大学 直解/集注/耕夫，中庸 直解/集注，论语 导读），无注句直过。触发框架为纯逻辑 NoteCuePlan（触发表：触发句=注块末句、触发点=该句在整轨时间轴上的句末，倍速经时间轴 scale 统一缩放；无音频句的触发点借相邻有声句界）＋NoteCueTracker（到点查询不消费、错位消费忽略、seek 后按位置 resync、轨尾 consumeUpTo 补念）；PlayerService 以 50ms 巡查驱动（提前量与跟读同公式），念注走独立 MediaPlayer、PlaybackParams 按 store.speed 施加（音频包为自然语速、缓存/包与倍速无关）
- 念注引擎＝云端预生成音频包（引擎选型经用户拍板：本地 sherpa-onnx TTS 方案取消）：NoteTtsEngine 接口输入「书＋实际版本＋注块键」输出本地可播放文件，注块键＝注数据条目键（块首句 id，与服务端打包线 blocks 清单、包内 manifest 的 key 同口径）。实现 PackNoteTtsEngine＋TtsPackStore：包按书＋版本一份，存 Gitee 私有仓 shixi-models 的 tts-packs/（与识读 ASR 模型同仓、同令牌、同 git blob 通道），索引 packs.json{bookId,version,file,size,md5,parts}，zip 内含 manifest.json{bookId,version,entries[{key,file,durationMs}]}＋mp3；下载支持整件与 2MiB 分片双路，逐件验 size＋md5（按落盘文件现算），ZipExtract 解压带路径越界（zip-slip）防护，staging 区验 manifest（书/版本对得上、条目非空）后整目录换入 App 私有目录 files/tts-packs/<bookId>/<version>/，失败不动已就绪旧包。包未下载时引擎回 ERR_NOT_DOWNLOADED，服务置 ncPackMissing 停发全部后续触发——正文播放零空停顿；包在但单条注不在包内只跳过该条
- 阅读页下载引导：开念注前本书＋当前版本的包未就绪→查索引（转圈不可取消）→确认框写明书名、版本全名与包大小→带进度下载→成功才真正打开听法并 toast；包未上架如实提示「还没备好」、查询/下载失败给「重试」、取消或失败保持关闭；念注开着时切换注释版本同理走引导（新包未下不静默失声）。设置页选注释版本只写 prefs，服务靠触发表绑定键（轨 id＋版本＋声线）自动重建
- 念注视觉标出：PlayerService.noteSpeakingFlat 暴露正在念的注块末句下标，阅读页轮询同步——横排 reader.html setNoteCue 给该注块元素加 .cue（朱砂底＋左边框）并在跟随开启时带入可视区，竖排/无注块元素时亮该句；竖排原生注栏在念注时钉住被念块（注栏关着也临时亮起）、页脚加「正在朗读注释」

### 口径不动
- 遍数判定仍只看正文音频进度（章监测在念注状态下整体让位、恢复后按新基线续测，念注停顿不产生遍数也不误判）；章界处理（单章循环回章首/章末停）与整轨完成在「正在念注」时押后——由章监测与 onCompletion 在执行前拦截、改走念注状态机，注念完后由 concludeNote 按押后类型（RESUME/CHAPTER/COMPLETION）续行，注不被掐断；轨尾押后的注只取 cue 表中触发点已过轨尾的最后一条，中途旧注不补念；听读并行双层循环不变；跟读模式、识读判读中不触发念注；用户暂停/切轨/切声/seek/关听法一律先收念注再走原路径

### 验收
- 桌面 harness：tools/notecue_harness/NoteCueHarness 34 项全过（输出存 harness_output_framework.txt）——块末触发与版本优先/回退、嵌套块（集注）内外块各自触发、无音频句块末借界定位、scale 缩放、空注跳过、tracker 到点/错位消费/resync/consumeUpTo、注块键＝块首句 id 对齐、ZipExtract 正常解压与 ../ 越界条目拒绝（原合成缓存层用例随 NoteAudioCache 删除撤下：包式引擎无逐句合成缓存，包本身即本地存量）
- 构建与包身份：bash build-manual.sh 全量通过；aapt badging 实测 versionCode 55 / versionName 1.31.0；BuildInfo 构建短号＝发布提交 e989a6c（dex 内实查）；dex 内实查 TtsPackStore、PACK_NOT_DOWNLOADED、tts-packs/packs.json 在位。APK size 43029663、md5 8000fbcca1ae328d0e4c66f62a27a9c0、sha256 c519c6166b71f1f0aec94a83024dbda70f054a922370bd18bddbebe3984848be
- 通道回读：GitHub Release v1.31.0 下载回读 APK md5 与本地逐字一致、update.json 与本地逐字节相同；Drive「安装文件」弦歌-v1310.apk（file/d/1ptwNFYW-X5o5R1g1knvRaUHTbSDplIvh）回读 size/md5 一致、旧版 v1.30 已移回收站（夹内只留最新版）；Gitee 发行仓 Release（id 1370418）已建、说明已换本版文案，update.json（1010 B）与 APK 整件（43,029,663 B）均上传成功、附件清单回读 size 一致（私有仓附件直链回读 403 系既有现象，与 v1.30 同口径以 size 级核对，App 更新走 GitHub 兜底不受影响）
- 行为层未验：本版为新功能、非修 bug，按规矩未过模拟器（本 VM 无 KVM 起不了）；念注状态机与 Android 胶水层只有代码复核＋编译级验证。真机待验：暂停/续播衔接听感、600ms 前导手感、章界/轨尾押后实况、视觉标出滚动、包下载真机速度与音质
- 音频包上架状态：六个包（大学直解/集注/耕夫、中庸直解/集注、论语导读）由服务端合成线按本版契约（shixi-models 仓 tts-packs/packs.json 索引＋zip＋manifest、key＝注块键）陆续上架；截至发版时包尚未上架，App 内开念注会如实提示未备好/走下载引导，不影响只听正文

## [1.30.0] - 2026-11-19

发布提交：37bab0d · 对比：https://github.com/gty3310/shixi/compare/v1.29.0...v1.30.0 · 标签 v1.30.0

### 新增
- 《论语》主页主卡改与《大学》《中庸》同式样：折叠头由旧汇总行（今日读了 X 篇 · 共 Y 遍）改为书名＋今日大字遍数（朱砂 30sp）＋统计行（沿用户勾选时段，默认今日·本周·上周·本月·总计）。各档口径：均为分章账（chapter_stats.json，与 v1.26 分章遍数同一本账）逐篇求和后 ÷20 篇折算、一位小数四舍五入（BookCountFormat.wholeBook 与 wholeBookToday 共用同一实现）；本周＝本周一至今日、上周＝上周一至上周日、本月＝本月 1 日至今日、总计＝分章账全部日期（沿 Store 既有日期口径）；ChapterStatsStore 新增 bookSumBetween / chapterSumBetween 区间合计。「本月进度 N/20 篇」缩为次要信息保留在今日行右端。无分章账的书组维持旧式样不变；大学/中庸整本书卡未动
- 篇行「今日 X 遍」可点改：展开后每篇行首行右端新增「今日 X 遍」小标（数出分章账今日合计）；点击弹编辑框（− ＋ 步进＋直接输数），以「目标值−当前值」走既有 adjustChapterToday 写回同一本分章账（增入手动份、减先扣手动份再扣自动份、下限 0 的既有语义不变），存后整表刷新、主卡即时跟变；不进章节页也能改。输入校验抽纯逻辑类 ChapterTodayEdit（空/非数字/负数/超 int 上限拦截、步进下限 0 上限封顶）。播放键、「阅读」键、点行其他区域行为保持现状不动

### 改进
- 注释改「注块」模型（导读一家）：ContentRepo 挂载口径改——导读（daodu）的 nt 全量 {t,a,b} 只落在解析覆盖段末尾句、段内其余句只写 {a,b} 块归属标记（attachNotes 整本路径与 attachDaoduToDoc 单篇路径同口径）；reader.html 新增 noteEndFor（按版本优先序取第一家在本句带注文者为渲染落点），注元素只在落点渲染，版本切换改 rebuildNotes 整批重建（各家块界不同、落点集合随之变），markNote 按当前句的块归属亮块尾那一份（同块内换句亮同一份）。效果：一条导读管连续几句时，原句逐句连排（拼音/标红/点句/跟随高亮照旧按句），导读只在块末显示一次，不再逐句重复
- 注块范围如实：直解/集注/耕夫三家维持旧口径逐句全量（挂载层对三家恒写全量、排版与旧版分毫不差）。三家在现数据里同为块注（《大学》直解 61 块、集注 65 块、耕夫 111 块，均覆盖全书 143 句），若同套「只显一次」其排版必变，与用户定版的「排版与现状分毫不差」冲突，故只显一次只对导读落地；竖排原生注栏按当前句取所在块的注（Sentence 字段仍逐句存覆盖块 NoteRef），语义与呈现不变

### 移除
- 导读注底来源行：reader.html 的 noteFooter 对 dd 返回空串、.ntf 加 :empty 整行隐藏；ReaderActivity.noteVerLabel 对 daodu 返回空串、注栏页脚改经 setNoteFooter 统一落字（空文案整行 GONE）。横排注块与竖排固定注栏两处「导读来源：lunyu.ai · 本注管第 X–Y 句」整行删除（含范围字样）。选版窗「lunyu.ai 白话导读」版本名及其说明（含「导读来源：lunyu.ai。」）保留不动——出处只在选版处出现一次（用户定版）。help.html 注释说明同步改口径；v1.29.0 的 WhatsNew 历史条目不动

### 验收
- 计数 harness：新增 tools/chapteredit_harness/ChapterEditHarness 36 项全过——输入解析（空/负数/非数字/超 int 上限拦截、大数 9999 通过）、步进下限 0/上限封顶、模拟分章账改篇后整本今日一位小数（5÷20＝0.3，HALF_UP）与五档聚合（今日/本周/上周/本月/总计）逐项对、负数目标拦截、清零后整本归零；BookCountHarness 11 项、CompletionHarness 13 项回归全过。如实：harness 的区间求和以镜像账本复刻 ChapterStatsStore 的键与 Store 日期口径（真实类依赖 org.json、桌面无直跑路径），真实类以 diff 逐行复核覆盖
- 注块数据对账（真实书数据离线模拟新挂载）：《论语》导读 499 块＝499 个全量落点、覆盖 1523 句，与 v1.29 生成报告（tools/lunyu_daodu_report.md）逐篇块数全对；子罕篇块 [52,53]（第 53–54 句）：第 53 句只有 {a,b} 标记、第 54 句为唯一全量落点
- 模板实跑：tools/reader_note_harness/note_template_test.js（node 抽 reader.html 真实函数＋真实子罕数据，数据文件同目录 zihan_flat.json）20 项全过——子罕 81 句只渲染 30 个注元素（＝块数）、第 53 句无注元素、第 54 句含该块导读且全文只出现一次、dd 页脚空串、markNote 块内两句亮同一份块尾元素、三家页脚文案与逐句渲染/markNote 旧口径不变
- 构建与包身份、通道：aapt badging 实测 versionCode 54 / versionName 1.30.0；BuildInfo 构建短号＝发布提交 37bab0d（dex 内实查）；包内 reader.html 实查 noteEndFor 在位、dd 页脚返回空串、「导读来源」零出现，help.html 同为零出现；dex 内「导读来源：lunyu.ai」仅存选版窗/设置说明与 v1.29 历史条目共 3 处（非注页脚路径）。APK size 43013279、md5 3aa8e1ebb6eb66ff910fb60d89d1494f、sha256 5ca9092c76ee274bad9e2f379ce1d1571b3dfc26db2a1f2ee36578a13603e909。通道：GitHub Release 下载回读 size/md5 逐字一致；Drive「安装文件」新版 弦歌-v1300.apk（file/d/11EAT0KE7NeJh88jFVbMGp78vwjLdQs9e）回读 size/md5 一致、旧版 v1.29 已移回收站；Gitee 发行仓已建 Release（id 1325942）并挂 update.json（875 B，与本地逐字同 size），且 APK 整件本次上传成功落地（43,013,279 B，与本地同 size）——v1.27–v1.29 连续三版被网络掐断的 Gitee 附件缺口在本版补齐（三版旧附件仍缺，补传脚本各自留存、仍列待办）
- 行为层未验：本版为功能改动、非修 bug，按规矩不过模拟器；主页新卡、篇行编辑弹框、注块排版在真机上的呈现待用户真机验收

## [1.29.0] - 2026-11-18

发布提交：52dac03 · 对比：https://github.com/gty3310/shixi/compare/v1.28.0...v1.29.0 · 标签 v1.29.0

### 新增
- 《论语》第一家注释「lunyu.ai 白话导读」：逐章把经文译成现代白话的导读（站方自称「审校白话导读」，以 1948 年《白话论语读本》——张兆瑢、沈元起编译、公有领域——为底本，经站方现代改写审校）。此前《论语》无任何注文件、阅读页点「注释」无内容，本版补上。版本名按用户定版直接用站名「lunyu.ai 白话导读」；每处注的页脚（横排注块）与竖排注栏页脚写明「导读来源：lunyu.ai」。阅读页选版窗新增第四家、设置「注释版本」分段同步加「白话导读」；默认版本仍为张居正直解，不动
- 数据与对齐（assets/notes/lunyu_notes.json，499 块）：由 tools/gen_lunyu_daodu.py 离线生成（脚本与对齐报告 tools/lunyu_daodu_report.md 同入仓库）。App 底本（注疏本系统，501 节）与站方底本（Legge 本，499 章）章划分有出入（公冶长、子罕两篇合/分不同）、个别字句亦不同，故不按序号硬套：逐篇以导读原文与 App 句子（textS 归一化）做序列 DP 文本对齐（章序句序不倒置、每章至少落一句、允许章后留白）。结果 499/499 章全落位，落位相似度无一低于 0.80；抽 6 章（含两章节选章）导读与源文本逐字比对一致、块界原文相似 0.988–1.000。生成中发现并修复一处上限截断：微子 18.6 全章 17 句超过初版单章上限 16 句、被迫丢首句，上限提至 24 后仅此一块变化、其余 498 块两次生成逐一相同
- 覆盖与缺口如实：导读覆盖 1523/1585 句（96.1%）。未覆盖 62 句全部有出处——站方对长章只给开头部分导读：先进 11.25 侍坐章后 25 句、季氏 16.1 后 21 句、季氏 16.13 后 8 句、宪问 14.26 后 4 句、卫灵公 15.41 后 3 句（这些句选导读一家时显示「本句暂无注释」，《论语》无其他家可回退）；另 1 句是注疏本编者案语片段（季氏 16.12 章首括号句，Legge 本无此句、站方导读自然不覆盖）
- 挂载与呈现：ContentRepo.attachNotes 版本表加第四家 daodu/dd（Sentence.noteDd）；《论语》单篇 rawJson 拼自 lunyuDoc、与 parseBook 是两棵树，仿 v1.27 古读标红先例另设 attachDaoduToDoc 对 lunyuDoc 挂 nt.dd，且 a/b 用篇内下标（单篇渲染句序从本篇起算，页脚「本注管第 X–Y 句」按篇内计才对）。reader.html 的 NOTE_VER_KEYS 与页脚标签、ReaderActivity 的 displayNote 回退次序（改程序化：选定家优先，其余按直解/集注/耕夫/导读）、竖排注栏页脚、选版窗、SettingsActivity 分段、help.html 说明同步接入；既有三家行为与默认版本未动

### 验收
- 数据自验（生成器对账）：499/499 章落位、零低相似落位；抽查 6 章导读逐字一致、块界吻合；两次生成差异仅微子 18.6 一块，截断面已清
- 模板实跑：node 直跑 reader.html 的 noteFor/noteFooter——选 dd 取 dd 且页脚为「导读来源：lunyu.ai · 本注管第 X–Y 句」；选 zj 仍取 zj（无回归）；只有 dd 时回退 dd 且页脚如实；无 nt 返回 null
- 构建与包身份：aapt badging 实测 versionCode 53 / versionName 1.29.0；BuildInfo 构建短号＝发布提交 52dac03（dex 内实查）；APK 内 assets/notes/lunyu_notes.json 回读可解析（499 块）；dex 内实查 daodu / daoduSpan / 「导读来源：lunyu.ai」/「lunyu.ai 白话导读」字符串齐备；APK size 43009183、md5 d8c1720a53e2e96dad76ddc332829403、sha256 307f5381944f59abf4cd95ce7fb00566d1276d2dd04c5002397b4844abd6e687。通道：GitHub Release 下载回读 size/md5 逐字一致；Drive「安装文件」新版 弦歌-v1290.apk（file/d/1FM1dN1HtijMFamPIPRMmUcf_2dErRgAP）回读 size/md5 一致、旧版 v1.28 已移回收站；Gitee 发行仓已建 Release（id 1322806）并挂 update.json（896 B），但 APK 整件流式上传约 6.5 分钟后被网络掐断（RemoteDisconnected）、附件未落地（无残件，附件列表只有 update.json）——与 v1.27/v1.28 同一症结，App 更新取不到 Gitee 包时自动走 GitHub 兜底、不受影响，补传脚本 ~/workspace/xiange-release-v1290/gitee_apk_v1290.py 幂等、列入补传待办（连同 v1.27/v1.28 两版）
- 更正（2026-12-03）：上行所记 Gitee APK 附件未落地一事已了结——随 v1.38.0 发版补传成功（201，附件清单 size 43009183 与本地一致），本版 Gitee Release 双附件（update.json＋APK）齐全；至此 v1.27.0–v1.29.0 三版旧欠账全部清零
- 行为层未验：本版为新功能、非修 bug，按规矩不过模拟器；真机上选版窗第四家、横排注块、竖排注栏的实际呈现待用户真机验收
- 版权口径如实记：导读系 lunyu.ai 站方编辑成果、无开放授权；站方全站无公开邮箱/联系表单、匿名运营，授权申请信已拟好但无处投递。入 App 系用户 2026-11-18 知悉上述状态后的明示决定（此前已定「先抓供个人参考」并拟信问授权，本日改定直接入 App、以站名作版本名）；版本名与每处来源行即署名。若站方日后提出异议，按用户承诺口径处理（配合撤下）

## [1.28.0] - 2026-11-17

发布提交：210600d · 对比：https://github.com/gty3310/shixi/compare/v1.27.0...v1.28.0 · 标签 v1.28.0

### 修复
- 阅读读完弹框四选项自 v1.26 起从未显示：ReaderActivity.Bridge.finishRead 的 AlertDialog 同时 setMessage 与 setItems——Android 的 AlertController 在设有正文（message）时只渲染正文、永不把选项列表（ListView）挂进视图树，列表被创建却静默丢失，用户点底部「已读到末尾 · 点此记一遍」只看到标题＋计数正文那张小卡片（记遍因在弹框前执行、照常 +1）。v1.26 提交 ce3e91a 把三按钮换成 setItems 时原样保留了 setMessage，即为引入点；全 App 仅此一处弹框中招。改法只动弹框构造段：删 setMessage，计数行改由 setCustomTitle 承载（两行 TextView：第一行「已读完一遍」、第二行小字「{track.title} 今日 +1 遍（今日共 {today} 遍）」，信息一字不丢）；setItems 四选项（再读一遍／回到第一页／留在本页／下一章）与各自动作、store.increment 在弹框前执行的记遍时机、finishDialogShowing 置位/复位逻辑全部原样不动；reader.html 不动

### 改进
- 古读标红加重：reader.html 的 `body.gdon ruby.gd rt` 样式由 `color:#9E3B2B` 改为 `color:#C8401F;font-weight:bold`。原 #9E3B2B 偏棕暗、且每页标红本就稀疏，用户真机感知为「拼音全黑」（排查实证标红链无缺陷：五份运行时书数据逐句离线模拟全数挂载零拒绝、node 实跑旗舰句位点全对、用户截图中《论语》夫 fú 本已标红）。#C8401F 取朱砂红区间（#C8401F～#D94B3A）饱和度最高、明度适中一端：在宣纸米白底上小字拼音也一眼可辨，同时与识读错字样式（#B03A2A、更深沉）的层级关系不变——两类同现时仍错字样式优先（规则特异性未动）。只改这一条规则，普通拼音不碰；整句与小句两条渲染路径共用此规则

### 验收
- 未经模拟器／真机验证（未验先发）：本机 VM 无 KVM、安卓模拟器未能启动，用户 2026-11-17 亲令未验先发（照 v1.26.0 先例）；弹框四选项与标红加重在真机上的呈现待用户验收
- 代码级验证：构建后 dexdump 复查发布 APK——finishRead 的 runOnUiThread lambda（lambda$finishRead$7）中 setMessage／setTitle 调用已消失，setCustomTitle／setItems／setOnCancelListener／show 各一处在位，两行标题的 TextView.setText 与弹框前的 store.increment 均在，四选项与计数行字符串常量齐备；node 实跑包内 reader.html 的 sentHTML 与 clauseHTML 两条路径渲染旗舰句「如惡惡臭，如好好色，此之謂自謙」，均恰含 3 个 class="gd"（惡 wù、好 hào、謙 qiè，位点与 v1.27 清单一致），包内 CSS 已为新色值＋粗体；改动面仅 ReaderActivity.java 与 reader.html 两文件（另版本/日志/README/WhatsNew 例行项），清单数据、遍数／循环／播放逻辑未动
- aapt badging 实测 versionCode 52 / versionName 1.28.0；BuildInfo 构建短号＝发布提交 210600d（dex 内实查）；APK size 42964052、sha256 8fd346fdf7a99a44d090009410060f37b1accbc4505dde9f88583176cbf22658、md5 2c9350e8e9436e1a90c11b3b593b8bb8。通道：GitHub Release 下载回读 size/md5/sha256 逐字一致、update.json 内容回读正确；Drive「安装文件」回读 size/md5 一致、旧版已移回收站；Gitee 发行仓已建 Release（id 1320666）并挂 update.json（795 B），但 APK 整件两次流式上传均在约 5 分钟时被网络掐断（RemoteDisconnected）、附件未落地（无残件），App 更新取不到 Gitee 包时自动走 GitHub 兜底、不受影响，补传待办（~/workspace/xiange-release-v1280/gitee_apk_v1280.py 幂等）；v1.27.0 的 Gitee APK 补传亦未成——第三次脱离会话重试以 SSLEOFError 告终、附件列表至今只有 update.json，同列补传待办
- 更正（2026-12-03）：上行所记 Gitee APK 附件未落地一事已了结——随 v1.38.0 发版补传成功（201，附件清单 size 42964052 与本地一致），本版 Gitee Release 双附件（update.json＋APK）齐全

## [1.27.0] - 2026-11-17

发布提交：608c50c · 对比：https://github.com/gty3310/shixi/compare/v1.26.0...v1.27.0 · 标签 v1.27.0

### 新增
- 古读标红：阅读（含跟读）时，读音不是现代常用音的字，其拼音标朱砂红（#9E3B2B，只红拼音、字本身不变色，reader.html 的 ruby.gd 样式）；设置「阅读」组新增开关「古读标红」（reader_prefs/gdRed，默认开），阅读页打开时读取、以 body 的 gdon 类控制呈现，关掉后拼音全部恢复常色；与识读错字同现时错字样式优先
- 标红清单（assets/content/gd/<bookId>.json）：《大学》60 字次／35 句、《中庸》138 字次／101 句、《论语》237 字次／205 句。由 tools/gen_gd_marks.py 离线生成（脚本与清单同入仓库，可复现）：逐字以书中拼音经 zhengyin.audit.classify_one 对 zhengyin-dict v0.3.1 现代读音字段（modern_readings／is_polyphonic／unique_reading／default）分类，D 类（多音字不读默认音／非多音字不读唯一现代读音；一、不变调按 audit 归一）才标；查字典用繁体字形（与正音审计同口径，避简繁字典行个别不一致，如 盡／尽）；字典未收的字不标（本批三本未收字次为 0）
- 挂载：ContentRepo.parseBook 与《论语》lunyuDoc 两路把清单写进句子对象的 gd 字段（句内汉字序号数组）；挂载带句内汉字数对账指纹，书库文本日后修订致句长变化时整句不挂、防错位标红；无清单的书（用户导入书等）零回退。既有遍数／循环／播放逻辑未动

### 验收
- 清单自验（纯逻辑）：三本逐句汉字数＝拼音数、零错位（1753／3569／15929）；生成所用《中庸》《论语》输入与在线书库现行文件 md5 逐字一致（b45734d9…／3fd8670c…），《大学》为 APK 内置文件
- 与正音审计集逐位交叉核对：《大学》标红 60 ＝ 钉音交集 48 ＋ 替字处 12（於 wu1、弟 ti4、乘 sheng4 等——审计按替字验收为 A，书中原字原音仍是古读，故标红）；只钉音不标红 112 处全为 B 类（多音字读现代默认音，TTS 为防语境漂移钉音，读音本身常用，故不标）。《中庸》标红 138 ＝ 交集 124 ＋ 替字处 14（知→智 8、大→太 2、於→嗚 2、帑→孥 1、既→餼 1，与 v0.4.1 语境审批准单逐一对上）；只钉音不标红 200 处全为 B 类
- 例字抽查：《大学》好 hào 10、恶 wù 7、乐 yào 1（「如恶恶臭，如好好色，此之谓自谦」句内：恶 wù、好 hào、自谦 qiè 标红，恶 è、好 hǎo 不标）；《中庸》知 zhì 8、辟 bì 2、好 hào 4、恶 wù 4；《论语》好 hào 14、说 yuè 3、恶 wù 3、知 zhì 1。《论语》「知者乐水，仁者乐山」书中拼音作 lè（非 yào），清单忠实于书中拼音、未标
- 行为层未验：真机上标红呈现、开关开闭效果、跟读模式同步呈现，待用户真机验收（本版为新功能、非修 bug，按规矩不过模拟器；已验为清单数据自验＋构建与包身份＋通道回读）
- aapt badging 实测 versionCode 51 / versionName 1.27.0；BuildInfo 构建短号＝发布提交 608c50c（dex 内实查）；reader.html 脚本过 node 语法检查；APK size 42964052、sha256 5ac0c872e36fb389674bf33fae3f2e224c3352dc84793be59f6f10e53c4b6b19、md5 8465bd0a9dc6594a7380e7e94281f497；包内含三份 gd 清单资产（assets/content/gd/daxue.json、zhongyong.json、lunyu.json）与识读原生库
- 更正（2026-12-03）：本版 Gitee 发行仓 Release（id 1320389）当年只有 update.json、APK 附件缺失一事已了结——随 v1.38.0 发版补传成功（201，附件清单 size 42964052 与本地一致），双附件齐全

## [1.26.0] - 2026-11-17

发布提交：32a63f4 · 对比：https://github.com/gty3310/shixi/compare/v1.25.0...v1.26.0 · 标签 v1.26.0

### 修复
- 全本循环失效（多曲目书每篇同篇重播）：根因是普通整本播放整轨播完走 CompletionPolicy.decide(loopEnabled, hasNextPlayable)，decide 无循环范围参数、循环开一律 RESTART，论语 20 篇每篇播完同篇重播。CompletionPolicy 新增纯逻辑 loopTarget(scopeChapter, hasNextInBook, multiTrackBook)：单章范围→RESTART_SELF、整书＋有下一曲→NEXT_IN_BOOK、整书＋书末＋多曲目→FIRST_OF_BOOK、整书＋书末＋单曲目或无书→RESTART_SELF；decide() 与 chapterBoundary() 一字不动。PlayerService 新增本书内助手 nextTrackInBook／firstTrackOfBook／currentBookMultiTrack（PlanBooks.bookIdOfTrackFull／tracksOfBook 口径，下一曲或首曲未选声 needsChoice 时返回 null），onCompletion 末尾与 finishFollowPass 两处 decide 开关同改：循环开改走 loopTarget（NEXT_IN_BOOK→playTrack 下一曲；FIRST_OF_BOOK→playTrack 书首曲、为 null 回退 replayFromStart；RESTART_SELF→replayFromStart），循环关保持原 decide 开关一字不动；两处开关之前的计数、chapterPlayback 分支与章界路径一律不动。听读并行双层循环口径随之成立：单章循环章末自动回绕不需点已读完、整书循环读完自动回书首、阅读模式不阻碍播放循环

### 新增
- 阅读模式「下一章」：ReaderActivity.finishRead 弹框由三按钮改选项列表（标题「已读完一遍」与文案不变、计数仍在弹框前完成），前三项「再读一遍／回到第一页／留在本页」行为不变（前两项 goTop、第三项仅关框）；仅当所属书内下一曲存在且 ContentRepo.hasContent 时追加第四项「下一章」，点之打开下一曲阅读页并 finish 当前页——单曲目书（大学／中庸，整书即一曲）与全书最后一篇均无此项
- 分章书遍数：ChapterStatsStore 新增 adjustChapterToday（今日合计 a+m 口径、下限 0 与 MainActivity.adjustToday 惯例一致，增入 m、减先扣 m 正数部分不足再扣 a，落盘与条目清理仿 add）；新纯逻辑类 BookCountFormat.wholeBookToday（Σ各章今日 ÷ 章数、BigDecimal 一位小数 HALF_UP，章数≤0 返回 "0.0"）；章列表页顶加今日整本大号遍数（28sp 加粗墨色）＋「今日整本」标签＋整本 −／＋ 小钮（整本 ±1 ＝逐章各 ±1、逐章下限 0），每张章卡片动作行加本章 −／＋ 小钮，均点后 buildList 刷新（页顶数字在 buildList 内按 Σ各章今日 ÷ 章数一并刷新）；既有「补记 +1 遍」等按钮与文案不动

### 验收
- 桌面 harness：CompletionHarness 13 项全过（原 decide 4 项不回退＋loopTarget 全组合 9 项：单章恒 RESTART_SELF、整书有下一曲 NEXT_IN_BOOK、书末多曲目 FIRST_OF_BOOK、书末单曲目与无书 RESTART_SELF）；BookCountHarness 11 例全过（(1,20)→0.1、(7,20)→0.4、(8,20)→0.4、(9,20)→0.5、(10,20)→0.5、(0,20)→0.0、(20,20)→1.0、(21,20)→1.1、(1,30)→0.0、(15,30)→0.5、(2,30)→0.1）
- 未经模拟器／真机验证（未验先发）：本机 VM 无 KVM、安卓模拟器 TCG 软件模拟未能启动（等待窗已过、无启动成功证据），用户 2026-11-17 亲令未验先发，照知行 v1.87.0／v1.88.0 未验先发先例；已完成的验证仅代码审查＋上述两套纯逻辑 harness（13＋11 项），全本循环、「下一章」、分章遍数的行为层待用户真机验收
- aapt badging 实测 versionCode 50 / versionName 1.26.0，包内含识读原生库（libsherpa-onnx-jni.so、libonnxruntime.so）与《大学》正音版音轨资产（daxue_aizz.mp3／.json）；BuildInfo 构建短号＝发布提交 32a63f4（dex 内实查）；APK size 42959730、sha256 b3b42677309ca136572f326f7219d07138ccba7cf71af73306a49cdf6b26243e、md5 2d2a1c827ba972f918a86bf98de59685

## [1.25.0] - 2026-11-17

发布提交：4c2f63c · 对比：https://github.com/gty3310/shixi/compare/v1.24.0...v1.25.0 · 标签 v1.25.0

### 新增
- 《大学》第三声「AI 朗读·正音版」：原声／AI 二元模型泛化为第三声 aizz——VoicePref 新增 VOICE_AIZZ、hasAizzVoice、voiceAudioAsset、isAssetVoice，偏好与位置归属（pos_voice）接受 aizz，voiceName 显示「AI 朗读·正音版」；ContentRepo 新增 loadVoice／loadAizz 泛化分发（bookForTrack、bookForVoice、scaleFor 与 ChapterListActivity 章轴同口径），缓存键 daxue#aizz 与旧 #ai 分开；PlayerService 的数据源、总时长（effDurationMs）与 activeVoice 按所选 assets 声音（ai／aizz）分发，切声仍走既有 mapPosition 按句对位；VoiceChoiceActivity 仅在有 aizz 资产时出第三张选项卡（名字＋试听），旧 AI 音轨与法师原声保留不删，其他书不出现该选项（《中庸》仍为原声／AI 两声）
- 音轨资产按 daxue_ai 既有方式入工程：assets/audio_ai/daxue_aizz.mp3（6,411,789 B，1 倍速，534.23 秒）＋daxue_aizz.json（93,709 B，143 句时间轴），普通 git add 入库（非 force-add），与 daxue_ai.mp3 同目录同引用法；包内实测 mp3 为 STORED 未压缩存储，openFd 直读成立

### 如实口径（不许改写）
- 本轨由正音终检过的纯文本版合成——SSML 钉音经小样实测未被云大围 402002 执行（判别句轉寫与纯文本一致），故按纪律走纯文本兜底；160 处钉音在音频里无锁、由引擎按语境读，属已知残余风险。选声页显示名仍按定案「AI 朗读·正音版」

### 验收
- 切声对位桌面断言全过：aizz 时间轴 143 句与《大学》原声内容包及旧 AI 轴逐句对位——句 id 序完全一致、textS／textT 逐句一致、章结构与各章句数一致、时间单调递增、总时长 534,229 ms、末句 endMs＝534,229；资产入工程后 md5 与源文件逐字一致（mp3 a5d4dea56ad4f68669e1823c39a83e5c、json f7228142e1685db8014549f84c81426f）
- aapt2 badging 实测 versionCode 49 / versionName 1.25.0，包内含识读原生库（libsherpa-onnx-jni.so、libonnxruntime.so）与三条《大学》音轨资产（daxue_aizz.mp3 STORED）；BuildInfo 构建短号＝发布提交 4c2f63c（dex 内实查）；APK size 42955634、sha256 1839de1dd10b39fc11949f9836e000bb6b251f2c4e5f99e5435ac00131472170、md5 192ed6dc29f5185fed5d3032379e8b68
- 真机未验：选声页第三选项的呈现与试听、正音版实际播放与切声对位听感、从 v1.24.0 应用内更新升到本版，待用户实测

## [1.24.0] - 2026-11-01

发布提交：3933af1 · 对比：https://github.com/gty3310/shixi/compare/v1.23.0...v1.24.0 · 标签 v1.24.0

### 新增
- 更新改「自动下载、点一次安装」：设置「应用更新」组新增「自动下载更新」开关（update_prefs 新键 auto_download，缺省视为开、默认开），与既有「仅 Wi-Fi 下载更新」「自动检查更新」并列
- 分流决策（纯逻辑 UpdateLogic.decideAutoDownload，自检与手动检查共用）：查到未被忽略的新版后——自动下载关 → v1.22.0 旧弹框流程（更新/以后再说/忽略此版本，点了才下）一字未动；自动下载开但「仅 Wi-Fi」开着且当前非 Wi-Fi → 本次不下、退回旧弹框；其余 → 立刻后台下载、不弹更新框，下载中只一条低优先级（IMPORTANCE_LOW）进度通知、带「取消」钮（经广播置位取消标志），不高打扰
- 就绪状态持久化：下载完成且 size+sha256 验过后写 update_prefs（ready_code、ready_version_name、ready_path、ready_notes，另存 ready_size/ready_sha256 供复查）；App 在前台弹「新版已备好」框（版本号＋说明＋安装/稍后，稍后不清除就绪），不在前台发通知「弦歌新版 vX 已下载 · 点此安装」，点之经新增透明落点页 UpdateInstallActivity 复用既有 install 入口（UpdateFileProvider＋ACTION_VIEW）调系统安装，不另起一套；下载失败/取消不留残件、不留假就绪、自检场景静默收尾下次再试
- 就绪健壮性：冷启动后台全校验复查就绪件（文件不存在/大小或 sha256 不过 → 作废清键删坏件、可重新自动下载；就绪版本已装上亦作废）；已有就绪件又查到更高版本 → 以下载更高版为准、新件验过后删旧件换就绪记录；手动「检查更新」时已有就绪件且就是最新版 → 直接呈现「安装」不重复下载，就绪件低于远端新版 → 走下载新版（自动关则弹框）的常规分流；清单取不到但手头有就绪件时手动检查亦直接呈现安装
- 忽略此版本语义不变：被忽略的 versionCode 不自动下载、不弹框、不发就绪通知（决策函数 ignored 判定在就绪判定之前）；手动检查仍可见（手动路径传 ignored=false）

### 验收
- 桌面 harness（tools/update_harness）直驱 UpdateLogic 本体 53 项全过：原 v1.22.0 的 39 项一条不回退（版本比较/忽略名单/双源回退/清单容错/分片/sha256 与校验四结论/24 小时节流）＋新增决策矩阵 14 项（自动开+网络允许→AUTO_DOWNLOAD、自动关→SHOW_DIALOG、仅-Wi-Fi 非 Wi-Fi→SHOW_DIALOG、被忽略→NONE、无新版/远端不高于本地→NONE、就绪==远端→READY_INSTALL 且自动关亦然、就绪低于远端按自动开关分流、就绪不高于本地按未就绪处理、就绪但被忽略→NONE），输出留档 tools/update_harness/harness_output_v1240.txt
- aapt2 badging 实测 versionCode 48 / versionName 1.24.0，包内含识读原生库（libsherpa-onnx-jni.so、libonnxruntime.so），构建日志无残缺警告；BuildInfo 构建短号＝发布提交 3933af1；APK size 36528857、sha256 224520a6cbe671b971ca7cf4fc8d92acc8808d065240c3e67d6c278ea6a70031、md5 5ab8d8423c7493c5bdc5c227a3ac5374
- 代码走查：下载核心抽为 downloadAndVerify 供对话框旧流程与后台新流程共用（逐源、校验不过删文件换源、落位同一口径）；前台/后台呈现判定走 Application.ActivityLifecycleCallbacks 追踪 resumedActivity；通知渠道分下载（LOW）/就绪（DEFAULT）两条，通知发送失败被吞掉不影响下载与就绪本身；update_prefs 与 cacheDir/updates/ 之外不碰任何用户数据
- 真机未验：自检触发自动下载、下载通知与取消、就绪弹框、通知点装、重启后就绪复查、从 v1.23.0 经新链路升到本版，待用户实测

## [1.23.0] - 2026-11-01

发布提交：1a218c3 · 对比：https://github.com/gty3310/shixi/compare/v1.22.0...v1.23.0 · 标签 v1.23.0

### 新增
- 复习页双页签：顶部原生分段切换「笔记 / 待熟」（样式与设置页状态钮同口径：朱砂实心白字＝选中、透明描边灰字＝未选）；上次页签持久化（ui_prefs/review_tab_weak），下次进复习页落回该页签；唯一覆盖入口＝识读流程结束——ReaderActivity.stopRecite 写 ui_prefs/force_review_weak_once 标记，MainActivity.onResume 消费后强制落「待熟」一次（另有 EXTRA_OPEN_REVIEW_WEAK intent 入口），不覆盖持久化记忆
- 「笔记」页签：直读 NotesStore（files/notes.json），只汇 note 正文非空条目（纯标记条目不汇）；聚合抽纯逻辑类 NotesDigest（按书分组，9621 六书序在前、其余按首次出现序；组内按 flat 句序升序），每条显示书名分组、章/句位置标签、整句原文与笔记全文；点条目复用既有 jumpToSentence（ReaderActivity.EXTRA_TRACK_ID + EXTRA_SCROLL_SENT_ID）落句，不另写跳转
- 「待熟」页签：原 review.html 四档内容（确定错/请确认/机器可能听错/漏读，含转正、勾销、长按删除等既有交互与统计口径）原样搬入，数据与行为零变化；WebView 按 DATA.tab 只渲染当前页签

### 修复
- PlanEngine 预计完成日错数（现场：计划 2026-11-01 启用、截止 2027-08-01 剩 274 天、总进度 1%、第 1 天《大学》读 1 遍，状态行报「慢于节奏 · 预计晚 601 天」）。601 来历：旧外推把近 7 天折算量固定除以 7——第 1 天 1 遍折算 1.0、假日均 0.143；剩余折算总量 125（大学剩 20 + 其余五本各 21），还需 ceil(125/0.143)=875 天，预计完成 = 今天+874 天，距截止日（今天+273 天）恰晚 601 天。新口径：数据不足（启用未满 7 天，或窗口内无有效进度的日子占多数）→ 中性档、预计完成日＝截止日、不报晚天数；窗口只数启用后的日子（至多 7 天），日均按窗口实际天数折算；护栏：预计晚天数 ≤ 剩余天数（预计完成日最远＝截止日＋剩余天数），任何输入不产出与剩余天数不成比例的数
- 未下载书手动记录入口缺失：v1.21.0 的手动入账只挂在计划页「今日」块、且只对当前阶段（「今日已按建议读完」仅当前阶段缺书时出现＋「记一笔」），阶段表里的阶段行没有任何点击监听，未轮到的未下载阶段无入口。本版：未下载阶段整行可点开手动记录弹层——现状一行（单位与总量取自阶段数据，如《道德经》共 81 章 · 已记 X / 1701 章·遍）、「今日已按建议读完」（当前阶段用引擎今日建议整额入账，与今日块旧钮同口径；非当前阶段引擎无今日建议，按 PlanEngine.stageDailySuggestion 每日基准量入账：分得天数＝剩余天数×本阶段 shareDays÷未完成阶段 shareDays 之和，建议＝剩余量÷分得天数取整、章级化为 K×N，如道德经基准 52 章·遍/日）、自定义「读了 X 章 · 每章 Y 遍」记一笔、最近记录列表（标「手动」）＋删最近一笔；入账统一走 PlanStore.addManualOn → plan.json manualEntries，记完即重建计划页与首页进度带。已下载阶段行点进 ChapterListActivity 章卡片（阶段行此前无点击，此为同书卡「章」入口一致的去处）

### 验收
- 桌面 harness：PlanHarness 43 项全过（原 37 项不回退＋新增 6 项：601 现场复刻→中性档且预计＝截止日、逐日照建议读预计不晚于截止日、两倍速度预计提前、极慢时护栏 lateDays≤remainingDays、道德经基准量 52、剩余天数/总进度现场值），NotesHarness 6 项全过（跨书分组、六书序、组内 flat 句序、空/空白笔记过滤、mark-only 排除、空/ null 输入），输出留档 tools/plan_harness/harness_output_v1230.txt 与 tools/notes_harness/harness_output_v1230.txt
- aapt2 badging 实测 versionCode 47 / versionName 1.23.0，包内含识读原生库（libsherpa-onnx-jni.so、libonnxruntime.so），无残缺警告；BuildInfo 构建短号＝发布提交 1a218c3；APK size 36524761、sha256 dac1d0462bd0daacc6996d7cb7e0754749d8b12791f5ac7fd159337471266b7b、md5 2eeef6f2677b18e3e6428f3ab3f3b9de
- 代码走查：阶段行点击分发（未下载→弹层 / 已下载→章卡片 / 已完成→无点击）、弹层三条入账路径均写 manualEntries 且返回计划页细账即变、笔记条目点击与识读复习条目共用 jumpToSentence、页签强制标记只消费一次
- 真机未验：页签切换观感、笔记跳转落点精度、手动记录弹层操作手感、应用内更新从 v1.22.0 升到本版的实际链路，待用户实测

## [1.22.0] - 2026-11-01

发布提交：0279c05 · 对比：https://github.com/gty3310/shixi/compare/v1.21.0...v1.22.0 · 标签 v1.22.0

### 新增
- 应用内更新（本版是最后一次需要去 Drive 手动装的版本）：冷启动节流自检（距上次检查满 24 小时才查、失败静默不打扰）＋设置页「应用更新」组手动「检查更新」（失败明示原因）；查到新版弹更新框（新版本号＋更新说明＋「更新／以后再说／忽略此版本」，忽略后该 versionCode 不再自动弹、手动检查仍能查到）
- 下载与安装：点「更新」同框转下载进度（百分比＋可取消）；下载源优先 Gitee 发行仓（公开仓 xiange-releases，只放 release 不放源码）、失败自动换 GitHub 本仓 Releases 兜底再试一次；下完先验 size 与 sha256，不符删文件并明示失败原因；验过后经框架 ContentProvider（工程零第三方依赖、无 androidx，故不用 androidx FileProvider 类，改用自有 UpdateFileProvider 实现等价的 content:// 临时授权共享）＋ ACTION_VIEW 调起系统安装；无「安装未知应用」授权时先弹引导去系统页一次性开启（新增权限 REQUEST_INSTALL_PACKAGES，仅此一条）
- 设置项（「应用更新」组）：「检查更新」行（带当前版本＋构建短号，沿用 BuildInfo）、「仅 Wi-Fi 下载更新」开关（默认关＝移动流量也可下载）、「自动检查更新」开关（默认开）
- 双源发行通道：update.json 清单（versionCode/versionName/apkFileName/size/sha256/notes/sources）随版同挂 Gitee 与 GitHub 两边 release；App 取数顺序先 Gitee latest release API、失败换 GitHub latest release API。通道形态实测：Gitee 发行附件单文件上限 100 MB（官方口径，连接器文档 2026-10-24 读数），本版 APK 整件小于上限 → 直挂整件、不分片；清单与 App 均保留分片形态支持（sources 某侧可为 parts 数组按序拼合）
- 纯逻辑类 UpdateLogic（无 Android 依赖）：清单解析、版本比较、忽略名单判定、双源回退判定、节流判定、size/sha256 校验判定，App 与桌面 harness 共用同一份源码；更新流程只读写 update_prefs 与 cacheDir/updates/，不碰 plan.json/records/tracks/chapter_stats 等任何用户数据

### 验收
- 桌面 harness（tools/update_harness）直驱 UpdateLogic 本体 39 项断言全过：版本比较三态、忽略名单命中/未命中/手动检查不受忽略影响、主源失败→兜底判定（含取消与 Wi-Fi 限制不回退）、清单字段缺失容错（缺 notes/缺单侧源可忍、缺 versionCode/无源判无效）、分片清单按序解析、sha256 已知向量与校验四结论（OK/大小不符/sha 不符/清单缺 sha 判失败）、24 小时节流四分支（harness_output_v1220.txt 留档）
- 发布后回读核对：GitHub 侧无令牌全程实测（latest API → 取回 update.json 解析出 versionCode 46 → 整件 APK 下载回读 size 与 sha256 与本地构建逐字一致）；Gitee 侧附件经令牌 API 回读 size 一致。已知限制（2026-11-01 发版当日查实）：Gitee 发行仓 xiange-releases 建仓时公开参数未生效、现为私有仓，且 Gitee 以「帐号安全评级较低」拒绝改公开（要求帐号先完成 2FA 或绑定可靠第三方帐号，属帐号本人操作）——在此之前 App 的 Gitee 源取不到清单，会自动走 GitHub 兜底源（功能不受影响）；帐号处理完把该仓设为公开后，无需改 App 即恢复 Gitee 优先
- 真机未验：冷启动自检弹窗实际触发、真实下载全程、调起系统安装与覆盖安装、忽略此版本与 Wi-Fi 开关的实际行为，待用户装 v1.22.0 后验（自 v1.22.0 起的下一版即可用应用内更新自验）

## [1.21.0] - 2026-10-30

发布提交：547ca91 · 对比：https://github.com/gty3310/shixi/compare/v1.20.7...v1.21.0 · 标签 v1.21.0

### 新增
- 阅读计划 / 9621 读经大挑战（一期全量，按设计方案 v2.2 定稿落地）：底栏改三栏「听读 / 复习 / 阅读计划」，原「历史记录」整块（月历 + 日明细，口径不改）迁入阅读计划页作「诵读日历」，复习页原样不动
- 期限驱动计划引擎（纯逻辑类 PlanEngine）：硬参数只有每本总量与截止日（默认开始当天起算、按日历月推 9 个月到同日序号、无同日序号取月末，含当天）；每日建议按剩余量 ÷ 配比分得天数动态重算并取整（整本整数遍、章级化为「读 K 章 · 每章 N 遍」），分母为 1 天或分得天数 ≤ 0 时建议即全部剩余；状态三档温和话术（比节奏快 / 正好在节奏上 / 慢于节奏 · 预计晚 X 天）+ 预计完成日，近 7 天无数据时预计 = 截止日；阶段按序推进、完成次日激活、窗口 [阶段开始日, 下一阶段开始日)，设置页可提前开始下一本
- 9621 预置六阶段（大学/中庸整本遍 21，share 4/7；论语篇 20×21=420 篇·遍 share 80 N=5；孟子卷 14×21=294 share 98 N=3；坛经品 10×21=210 share 40 N=5；道德经章 81×21=1701 share 32 N=2）与自定计划同构编辑（无每日量字段、实时互算一行、shareDays 按总遍数×单遍时长估算可微调）；PlanStore 存 files/plan.json（仿 NotesStore 原子写，删书不丢），暂停/恢复、改截止日即全盘重算、改未开始阶段遍数、结束计划（历史保留）、重新开始（只清计划进度，不动 records 与 chapter_stats）
- 章即小书：大学/中庸/论语章卡片列表（编号 + 章题、累计/今日遍数、上次日期、约时长），章账 chapter_stats.json 按 书×章×日期 记 auto/manual 两路；章级自动计数由纯逻辑类 ChapterProgressTracker 判定（自然越过章界才计、进入章时基线防拖到章尾附近误计、整本连播逐章计、单章循环每满一遍计；跟读与识读会话期间暂停监测；整轨播完 flush 兜底末章）
- 循环范围 loopScope ∈ {整书, 单章}（reader_prefs 持久化、默认整书）：章卡片与阅读页均可切换；播完去向经 CompletionPolicy.chapterBoundary 判定（章级播放 + 单章范围 + 循环开 → 回绕本章；章级播放 + 整书范围 → 停在章尾；整本播放 + 单章范围 + 循环开 → 到章末回绕）；播放条既有循环开关行为不变
- 缺书阶段手动记账：今日块「今日已按建议读完」（今日达标线整额入 manualEntries）与「记一笔」（章数 × 每章遍数或直接遍数）；已下载书阶段同样可手动补记，章卡片补记 +1 遍标手动
- 首页今日进度带（候选 A）：书卡列表上方一行建议/已读/还差 + 极细进度线，仅 active 计划时渲染，点按跳阅读计划页；当前阶段是缺书时照样显示
- 计划页有计划态四块：头部（计划名、截止 + 还剩天数、总进度条、三档状态行）、今日块（整本阶段每单位一圆满者朱砂、章级读法话术、达标后只显示「今日建议已完成」、阶段将满且有未读章时安静提示）、阶段表（六行固定 + 章级细账注记）、原表建议节奏小字留底、近况热力格（单色低饱和、今日描边）

### 验收
- 桌面 harness（tools/plan_harness）直驱 PlanEngine、ChapterProgressTracker 与 CompletionPolicy.chapterBoundary 本体 37 项断言全过：截止日默认推算（含 1 月 31 日 +1 月到 2 月末、闰年）、剩余天数含两端、配比分天后逐日模拟照建议读在截止日前读完且末日建议 = 全部剩余、整数化（整本整数遍、章级 K×N ≥ 取整建议）、改截止日逆推变化、三档三分支、无数据预计 = 截止日、总进度折算、阶段完成次日激活与窗口、提前开始关窗保量、章界计数四案（正常播过计 1 / 拖到章尾附近播完不计 / 整本连播过两章计 2 / 单章循环两圈计 2）与章界去向矩阵 6 项（harness_output_v1210.txt 留档）
- 代码走查：三 Tab 切换与诵读日历原 records 数据可达、计划页两态渲染、章卡片双通道入账、单章/整书循环互斥与持久化、缺书阶段一键入账进 manualEntries 且汇总正确、编辑页无每日量字段、删书后 plan.json 与 chapter_stats.json 仍在（独立文件、不随删书路径清理）
- aapt2 badging 实测 versionCode 45 / versionName 1.21.0，构建含识读原生库、无残缺警告，BuildInfo 构建短号＝发布提交 547ca91。真机未验：章界计数在真实播放的触发时机、单章循环回绕听感、Tab 切换与页面渲染观感，待用户实测

## [1.20.7] - 2026-10-29

发布提交：dd35a15 · 对比：https://github.com/gty3310/shixi/compare/v1.20.6...v1.20.7 · 标签 v1.20.7

### 修复
- 循环播放失效（用户真机实报：播放条显示单曲循环开、一本读完却停）：根因一＝主界面播放条的「单曲循环 开」自 v1.7.0 起是写死文字（布局里无 id、无点击处理、从不读真实开关），标题「正在循环播放」也只要在播就无条件显示；真实开关（reader_prefs/loop → PlayerService.loopEnabled）只在阅读页与总设置页可见可改——开关在别处关掉时，主界面照样显示开，播完却按关的口径自动接下一本或停下，两处脱节正是用户怀疑的「某个功能冲突」。修：该文字加 id 并成真开关——显示只认真源（服务字段，服务不在时读同一份持久化）、点它经 setLoopEnabled 修改并持久化；标题按真状态分「正在循环播放／正在播放／已暂停」
- 根因二＝播完路径两处静默停播：其一，replayFromStart 的 catch 全吞异常，播完重播装载一失败就无声停在结尾、界面还显示在播——现失败时兜底走一次 playTrack(current) 完整装载（一次性标记防死循环，每次播完判定前与切歌时清零），再失败才如实落回暂停态。其二，循环关自动接播时 playTrack 若撞上双声音书的「未选声」门会直接返回不播、advanceToNextTrack 却报成功（息屏时选声页还会被系统后台启动限制拦下）——新增 nextPlayableTrack：未选声的书不算可接播，播完如实停下，等用户手动点开时选声
- 播完去向抽成纯逻辑类 CompletionPolicy（decide(循环开关, 有无可接下一本) → RESTART／ADVANCE／STOP），普通播放的 onCompletion 与跟读的 finishFollowPass 共用同一判定；遍数计数仍在判定前统一完成（口径不变），计数与循环不再互相牺牲。排查排除项：SpeedRestarter 只由改速触发、FollowGate 只在阅读页边沿判定，均与播完路径无涉；跟读模式与声音轨（原声／AI）不改变去向矩阵

### 验收
- 桌面 harness（tools/completion_harness）直驱 App 的 CompletionPolicy 本体 4 项断言全过：循环开×有/无下一本→RESTART；循环关×有可接→ADVANCE；循环关×无可接→STOP（harness_output_v1207.txt 留档）
- 代码走查：主界面循环显示与点击、服务真源、持久化三者同键（reader_prefs/loop）；onCompletion 与 finishFollowPass 均已改走同一判定；aapt2 badging 实测 versionCode 44／versionName 1.20.7，构建含识读原生库，BuildInfo 构建短号＝发布提交 dd35a15。真机未验：开循环拖到结尾听回绕接续与计数 +1、关循环时标题与接播行为、回绕间隙听感，待用户实测

## [1.20.6] - 2026-10-28

发布提交：2dacb35 · 对比：https://github.com/gty3310/shixi/compare/v1.20.5...v1.20.6 · 标签 v1.20.6

### 变更
- 播放条把手「︿ 上拉展开字幕」改「进入阅读界面」（用户审定方案一）：点按与上滑（fling）两手势都打开当前播放音频的阅读页——手势判定抽成纯逻辑类 HandleGesture（点按恒 OPEN_READER；上滑须位移明显向上、带向上速度、纵向主导三门槛齐备，其余手势一律不触发），两路与卡片/篇行「阅读」钮最终都汇到同一 openReader（同一函数、同一参数），落点（当前句高亮、跟随状态机口径）与从卡片进阅读页且正在播放时完全一致，播放全程不中断。原字幕展开层早已无实体（v1.14.1 已摘其上滑手势、把手改开阅读页），本版清掉其最后残留：把手旧文案、无当前曲目时提示里的「展开字幕」字样
- 未触碰：播放条其余部分（进度条、±15 秒、单曲循环、倍速 chips、悬浮字幕钮）、主界面卡片长按拖动排序；尚无当前曲目时播放条的显隐沿用现状逻辑，无新增空态入口

### 验收
- 桌面 harness（tools/handle_harness）直驱 App 的 HandleGesture 本体 8 项断言全过：点按→OPEN_READER；典型上滑、带小横偏上滑→OPEN_READER；下滑、横滑、位移过短、慢拖、零速度→NONE（harness_output_v1206.txt 留档）
- 代码走查：MainActivity 中点按（onSingleTapUp）与上滑（onFling）都只经 HandleGesture 判定后调 openReaderForCurrent→openReader，与卡片入口同函数同参数；「展开字幕」在布局与代码中已无用户可见残留（仅存版本沿革注释与更新日志的历史记述）。真机把手可点范围、进页落点听感待用户实测

## [1.20.5] - 2026-10-28

发布提交：aa01e75 · 对比：https://github.com/gty3310/shixi/compare/v1.20.4...v1.20.5 · 标签 v1.20.5

### 新增
- 《大学》第三家注解《耕夫讲经典》（用户定稿并入）：与张居正《四书直解》、朱熹《四书章句集注》并列——注释选版窗新增第三块、设置页「注释版本」同步三选，默认仍为张居正。显注口径与既有两家完全一致、未为耕夫开任何特例分支：选定家优先、无块覆盖时按固定次序回退其他家、页脚如实标实际显示的那家与块范围；横排页内注块（reader.html）与竖排原生注栏（ReaderActivity）同口径，ContentRepo 挂载只在版本表里多一行 {"gengfu","gf"}
- 注解数据按句挂载（与既有两家同文件同构）：直接挂注 110 句、计入跨句 span 覆盖 139/143 句；未覆盖的 4 句（s33、s41、s103、s106）均为引文起句碎片或短句，其讲解随相邻句的注解呈现
- 第五章 12 段专题发挥（无我、缘起性空、内圣为体外王为相、修身见效周期、易经三义等，在定稿中集中位于第五章首句之后、无逐句对应句）按用户裁定（甲案）整体附于第五章末句 s56「此謂知本。」的耕夫注：备数中 s56 本注为空（其句由 s53 听讼注 span 覆盖），12 段作为 s56 自有注块写入，在既有「多块覆盖取起点最晚」规则下恰于 s56 处显示，s53 听讼注对 s53–s55 的覆盖与页脚范围不变；各段以空行分隔、段内文字与定稿逐字一致（不易／变易／简易的加粗领字在纯文本注中即段首「不易：」等，引号体例从定稿）

### 验收
- 数据合并断言全过（38 项）：143 键齐全；原 zhijie/jizhu 四字段逐字未变、两家注块覆盖判定与合并前逐句一致；耕夫非空 111 句＝备数 110 句＋s56 附录，除 s56 外与备数逐字一致；s56 含 12 段专题（与定稿 docx 及备数对齐报告第七节全录逐段逐字对照、顺序与空行分隔均断言）；覆盖模拟（与 ContentRepo 同规则）139/143、未覆盖清单与对齐报告一致；并入数据全文「张老师」「郭天宇」各 0 处（他人名郭路生 1 处在 s58、与备数一致）
- 桌面抽验：s1、s47（span＝6 的跨句注）的耕夫注逐段均为定稿 docx 原段落；阅读页切换逻辑 harness（Node 直跑自 reader.html 抽出的 noteFor/noteFooter 本体）9 项断言全过——耕夫可选可达、默认张居正不变、三家优先级与回退次序、span 页脚范围文案、空注返回 null。真机注释切换观感（选版窗第三块、竖排注栏页脚「耕夫讲经典」）待用户实测

## [1.20.4] - 2026-10-28

发布提交：72b1f91 · 对比：https://github.com/gty3310/shixi/compare/v1.20.3...v1.20.4 · 标签 v1.20.4

### 修复
- 高级版识读模型下载必失败（v1.20.1 引入，用户真机实报：先在 0.0/0.0 假死、最终报「仓内找不到文件：sensevoice/model.int8.onnx」）：根因在下载计划构建顺序——旧代码对每个文件先按整文件名查 git tree 的 sha、之后才读 delivery 判定分片；仓里只有 115 个分片、没有整文件，查 sha 必然落空。基础版 encoder（11 片）同病，此前被 ensureSet 的 catch＋HuggingFace 静默兜底掩盖。修法：计划构建抽成纯逻辑类 ModelPlans（App 与桌面 harness 共用同一份），统一先读 delivery 定整件/分片——分片文件跳过整文件 sha、逐片校验 parts 路径全部命中树索引、片大小合计＝内置整件大小，缺片报错点名具体分片；整件文件才查整文件 sha。校验不放松：清单 size/md5 对内置值逐项核对、基础版 assembled_size/md5 核对、拼合后整件 size＋md5 兜底全保留
- 错误不再被兜底掩盖：基础版 Gitee 路线失败改走 HF 前，原始原因记入下载状态（DlState.giteeError）与日志；HF 兜底最终失败时，失败提示包含 Gitee 侧原始原因，不再只报 HF 的错
- 前置阶段不再假死：取文件索引/清单/建计划期间，对话框显示「正在获取文件清单…」＋不确定型进度条；前置阶段重试总时长上限 90 秒，到时必进失败态

### 新增
- 「只用基础版」出口（用户追加）：引擎偏好为高级版而高级模型未下载时，识读触发的下载框恒有一项基础版出口——基础版未下载时是「只用基础版 AI（约 25 MB）」（只下基础版、下完即可识读），已下载时是「改用基础版 AI（已下载，立即识读）」；点选即把引擎偏好切回基础版并持久化（RecitePrefs），此后点识读不再弹高级版下载提示。设置页模型区同享此出口（引擎切换与模型状态行弹出的同一对话框），且基础版已就绪、高级版未下载时状态行显示「已下载 · 高级版未下载 ›」、点开仍可日后自取高级版——拒绝不封死；引擎分段控件随偏好回刷保持一致

### 验收
- 新增桌面 harness（tools/model_harness）作发版门禁：连真实仓（trees 索引 132 条）＋真实清单＋真实令牌，直接驱动 App 的 ModelPlans 本体跑计划构建——基础版 4 件＋高级版 2 件计划全部构建成功、高级版 115 片逐片 sha 全命中且片大小合计＝内置整件大小、只用基础版路径只含基础版 4 件、基础版已就绪时计划为空、两条缺片负例（SV part037／基础版 encoder part03）均报错点名该片，共 14 项断言全过（harness_output_v1204.txt 留档）。真机下载全程与出口交互待用户实测

## [1.20.3] - 2026-10-27

发布提交：47ff8cd · 对比：https://github.com/gty3310/shixi/compare/v1.20.2...v1.20.3 · 标签 v1.20.3

### 变更
- 启动图标换新（用户 2026-10-27 选定「甲·书院式」定稿）：深橄榄绿底、白色竖椭圆、橄榄色「弦歌」竖排。字形取汉典《说文解字》小篆矢量原形（弦、歌各经另外两个独立来源交叉核对结构一致），只换色排版、笔画未动；非 AI 凭空绘制（此前 AI 稿一稿歌字画错、余稿皆现代体冒充，已全数作废）
- 图标工程化：自适应图标（背景＝采样自定稿的纯橄榄绿 #6E6F3E 层；前景＝定稿图等比缩至 66% 居中，白色椭圆高约 61dp、收进 66dp 安全圆，前景自带的橄榄色边与背景同色无缝），另备各密度传统方形图标与圆形裁切图标（定稿椭圆整体落在内切圆内，圆裁不伤字形），Manifest 补 roundIcon
- 本版仅换图标：未动任何功能代码、数据结构与包名；构建前逐密度渲染预览（圆形/圆角方形遮罩＋96px 小图）自视核对构图不破

## [1.20.2] - 2026-10-27

发布提交：a9c0876 · 对比：https://github.com/gty3310/shixi/compare/v1.20.1...v1.20.2 · 标签 v1.20.2

### 修复
- 播放中途改倍速出现毛刺声（用户真机定位：只在播放中改速时出现，暂停后以同样速度重播则干净；AI 轨高频齿音丰富只是让毛刺更明显，离线定速渲染测不出这一扳机）：扳机为 MediaPlayer 播放中 setPlaybackParams 改速。改法：setSpeed 在播放中改走内部重启——记精确位置 → 暂停 → 应用新速度 → seekTo(SEEK_CLOSEST_SYNC) 回原位 → 重播，全程不翻转 playing 字段，通知/悬浮窗/当前句锚点无可观测中断；暂停或未就绪时只记参数，各起播入口在 start 前本就重新 applySpeed，起播即定速。编排抽成纯逻辑类 SpeedRestarter（Ops 接口落地播放器原语），并以内部重启标记与 v1.19.0 FollowGate 隔离：ReaderActivity 的暂停→播放边沿检测在标记期间跳过判定、只同步基线，内部重启绝不误入跟随；跟读/识读逐段起播本就每段新起播，未动其状态机，改速与其共用 setSpeed 入口、重启只碰播放器原语不触其字段。桌面 harness（tools/speed_harness，真实 FollowGate＋SpeedRestarter 类）14 项断言全过：重启路径与动作顺序、位置保持、标记生命周期、改速前后 FollowGate 状态不变、跟随中改速不被扰动、暂停改速不起播且参数待起播生效、真实用户边沿仍生效

### 变更
- 应用更名「时习」→「弦歌」（出《论语·阳货》武城弦歌，用户当日语音定名，xián 非 xuán）：启动器 label、主页标题、帮助页（含旧名出处句改述为武城弦歌）、通知标题兜底、悬浮窗占位名、通知渠道描述、权限弹窗正文等可见字样全数更换；包名 com.ti.songdu、GitHub 仓库名与全部数据结构（书库/记录/偏好/令牌）不动，覆盖升级数据无损；启动图标本版未换（新 logo 另行定稿）
- 顺带对齐 BuildInfo.VERSION_CODE 与清单 versionCode（v1.20.1 构建脚本里 BuildInfo 滞留 37，可能使更新日志弹框不按版触发；本版起两处同为 39）

## [1.20.1] - 2026-10-27

发布提交：929d47c · 对比：https://github.com/gty3310/shixi/compare/v1.20.0...v1.20.1 · 标签 v1.20.1

### 修复
- 识读模型下载失败（v1.18.0 引入，真机必现于高级版）：三层根因叠加——①下载对话框用 setMessage＋setItems 拼选项，在用户机上选项未呈现，只剩标题与「取消」，下载无从点起（入口全量追踪确认：设置页引擎切换、设置页模型状态行、阅读页识读首启、ReciteSession 缺模型四处全部汇到这一个对话框，无漏改的旧流程）；②模型仓 contents API 对高级版第 8 个分片（part007）定点截断：桌面按 App 相同请求方式实测，三次尝试都恰好少 187,678 字节（1,909,474/2,097,152），属确定性失败、重试无用；同一分片经 git blobs API 完整通过（size 与 md5 全对），线上清单与代码预期逐项一致、排除清单问题；③旧下载无断点续传：拼合文件每次尝试从第 0 片截断重来，任一片耗尽重试即整单作废
- 模型下载改走 git trees＋git blobs 通道（同一令牌、同一流式 base64 解码、逐片＋整件 md5 校验不变；书库小文件仍走 contents，不受影响）；基础版保留「Gitee 路线失败→HuggingFace 兜底」
- 分片断点续传：已验合格的分片落盘保留（parts-<文件名>/），失败、取消、重试都只补缺片，不再从头重下
- 下载对话框改自定义视图：选项为真实按钮；点选后同对话框切下载态——确定型进度条（已下载/总字节＋百分比）、可取消；失败切失败态（原因明示＋重试＋关闭），告别只闪一下的失败 Toast 与不可取消的转圈框；已有下载在跑时打开对话框直接挂其进度
- 设置页「模型状态」行在下载中同步显示百分比

## [1.20.0] - 2026-10-27

发布提交：d6cf2fb · 对比：https://github.com/gty3310/shixi/compare/v1.19.0...v1.20.0 · 标签 v1.20.0

### 新增
- 《中庸》双声音：法师原声之外新增 AI 朗读（音轨与逐句时间轴随 APK 内置），选声页、首播门、设置页重选、switchVoice 按句切声与《大学》同一套机制；《中庸》文字与法师音轨仍走书库下载，互不影响，未下载《中庸》的用户不出现声音入口

### 改进
- 《大学》AI 朗读音轨换声：改用腾讯云语音合成的沉稳男声逐句整本生成，替换旧声；1 倍速母带＋逐句实测时间轴（breaks 为估算），双书共 444 句合成回执逐句核对为同一音色
- 设置页「朗读声音」按书分行：《大学》常驻；《中庸》行以该书已下载（预置曲目在列表中）为显现条件

## [1.19.0] - 2026-10-27

发布提交：8b5f67b · 对比：https://github.com/gty3310/shixi/compare/v1.18.0...v1.19.0 · 标签 v1.19.0

### 改进
- 阅读跟随规则重做（用户定稿状态机 FollowGate）：进入跟随只有两路——点顶栏「⇓ 跟随」钮、或播放器由暂停变为播放；退出只有手滑动一路，脱离后绝不自动恢复；暂停且不跟随时阅读器绝不自动跳转，播放且不跟随时句进度照常推进、视图不动
- 横排手动滑动判定改 12 px 位移阈值：点按抖动与点句触摸不误触退出；程序滚动（scrollIntoView/scrollTo）不产生 touchmove/wheel 事件，天然不会误判为手滑
- 竖排在布局变化（字号/旋转/繁简）重分页时按跟随态选锚点：跟随中回当前句所在页，不跟随时留在用户正看的页

### 修复
- 书播到一半暂停后进阅读模式自己读，页面不断自动跳回暂停处那一句
- 播放中手动滑动看别处，6 秒后又被自动跟随拉回（旧「手动滚动后暂停跟随、6 秒自动恢复」口径普通播放已废除；跟读模式保留旧口径不变，识读不受影响）

## [1.18.0] - 2026-10-27

发布提交：91198a2 · 对比：https://github.com/gty3310/shixi/compare/v1.17.1...v1.18.0 · 标签 v1.18.0

### 新增
- 识读双引擎：设置页「识读」组可选主引擎——基础版 AI（约 25 MB）／高级版 AI（约 239 MB）；界面只用这两个名字，真实模型名只出现在 ⓘ 说明弹窗与帮助页
- 高级版离线大模型接入：按停顿分块（单块 ≤25 s）识别＋伪 partial 递进喂对齐器，跟随延迟沿用 1200 ms
- 双引擎复核：两引擎都在位时，副引擎逐块复核主引擎产出，产出双报一致证据
- 加权判定 v2：S＝W（先验）＋E（音素距离）＋C（双引擎一致，同字同错音 +2）＋K（雪崩折扣），阈值 2 定确定错；低先验单引擎 SUB 永不计确定错
- 复习页分档：主列表（确定错＋四类高权重被报字）／「请确认」人工确认区（一键转正或勾销（字,音）组合，持久化）／「机器可能听错了」折叠区／漏读折叠区
- 更新日志机制：新版首次打开弹一次（可下滑看最近 6 版，含试用路径与为什么改），设置页「关于」常驻入口；版本显示带构建提交短号（构建时注入）

### 改进
- 模型下载二选一：只下载基础版／基础版＋高级版一起下载；已下载不重复下，进度与重试沿用既有下载器

### 修复
- 对齐器段首 DEL 锚点卡死（离线只喂 final 时整段停摆）
- 对齐器重锚回退导致的同一错字重复提交计数（epoch 内事件去重）

### 移除
- 旧识读统计口径作废：新建 recite_stats_v2.json 重新累计；旧 recite_stats.json 原样保留在设备上，App 不再读取/展示（不删用户数据）

## [1.17.1] - 2026-10-25

### 改进
- 《大学》AI 朗读音轨换声重录：改用中文原生男声逐句全本重录，合成回执逐句核对

## [1.17.0] - 2026-10-25

### 新增
- 《大学》双声音（法师原声／AI 朗读）与首播选声页，VoicePref 按书记忆，位置跨声音映射

## [1.16.2] - 2026-10-24

### 改进
- 识读模型下载源切 Gitee 模型仓（清单驱动、分片拼合验 md5），失败回退 HuggingFace 主源/镜像

## [1.16.1] - 2026-10-24

### 新增
- 帮助页「识读：它听你读」一节；设置页阅读组给识读钮补显隐开关

## [1.16.0] - 2026-10-24

### 新增
- 识读核心（端侧流式识别＋音节对齐跟随＋错字标红）＋底部三栏＋复习页＋点句笔记/三色标记

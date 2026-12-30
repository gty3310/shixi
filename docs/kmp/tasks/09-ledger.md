状态：待做
依赖：04

# 09 账本与存储

最容易弄丢用户记录的一张，建议交给能力强的模型。动手前读完 `AGENTS.md` 和 `docs/adr/0001-single-source-of-truth-for-practice-stats.md`。

## 要做

1. 在 shared 定一个小接口 `TextFiles`：按名字读一份文本、整份原子写入。安卓侧实现沿用现在「写临时文件再改名」的办法。
2. `ChapterStatsStore`、`PassCounter` 的规则部分搬进 shared，通过接口读写。安卓侧保留同名入口 `PassCounter.get(Context)`，调用方不用改。
3. `Store` 里曲目账和曲目表的数据部分同样处理；与播放、下载有关的留在安卓。
4. 当天日期由外面传入，规则里不自己取。

## 不许变

- 文件名 `chapter_stats.json`、`records.json`、`pass_events.json`、`pass_session.json` 以及其中所有键。
- `PassCounter` 仍是唯一记账入口，仍按去重键保证同一遍只记一次。
- 现在的写入次序：先记两本账，再写去重键。

## 验收

- PassIntegrationHarness 要跑到：设 `LUNYU_JSON`、`ZHONGYONG_JSON`（内容包向所有者要）。拿不到就在交接里写明没跑。
- 新增测试：旧版写的四个文件，新版读出的今日、本周、累计数完全一样；写到一半断电，旧文件还在；同一事件报两次只记一遍。
- `tools/check_single_writer.sh` 绿灯。基线因文件搬家要改时，把每一条的去向列给所有者看过再改。

## 交接

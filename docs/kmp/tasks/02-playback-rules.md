状态：待做
依赖：01

# 02 播放与章节的小规则

都是没有外部依赖的小类，最适合第一次上手。按这个次序转：

`BoundaryEcho`、`ChapterProgressTracker`、`ChapterTable`、`ChapterTodayEdit`、`CompletionPolicy`、`LoadStartPolicy`、`LastPosition`、`PositionCheckpoint`、`MarkRange`、`SentenceSelection`、`SpeedRestarter`、`DurationFmt`、`BookDurationLine`（用 `DurationFmt`）、`SpeedControl`、`PlaybackStarter`（用 `SpeedControl`）、`KokoroVoices`、`ReplySpeaker`

## 注意

- `SpeedControl` 用了 `Locale` 做格式化，手写替换并对拍 0.5–10 之间每 0.01 一档的显示文字。
- `PlaybackStarter`、`SpeedRestarter` 里有给安卓侧实现的接口，保持为 `interface`。

## 验收

- `tools/check_all.sh` 全过，重点看 Speed、SpeedControl、Playback、Resume、Completion、ChapterEdit、BookDuration。
- `PlaybackStarter` 与 `SpeedControl` 做新旧对拍。

## 交接

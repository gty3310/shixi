状态：待做
依赖：01

# 03 跟读、念注、每日选段

`FollowChunker`、`FollowGate`、`FollowTiming`、`HandleGesture`、`NoteCuePlan`、`NoteCueTracker`、`NotesDigest`、`ReadAloudCursor`、`DailyAnchor`、`DailyPicker`、`SrtParser`

## 注意

- `SrtParser` 用了 `java.util.regex`，换成 `Regex`，拿 `app/src/main/assets/srt/` 下的真实字幕对拍。
- `FollowChunker` 按标点切句，拿 `app/src/main/assets/content/daxue.json` 全文对拍。
- `NoteCueTracker` 有状态，做随机操作对拍。

## 验收

`tools/check_all.sh` 全过，重点看 NoteCue、Daily、ReadAloud、Handle、V1370。

## 交接

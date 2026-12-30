状态：待做
依赖：04

# 08 其余数据规则

- `Track`、`DocRegistry`（用 `Track`）、`BookPositionTable`（用 `LastPosition`，先等 02 完成）
- `BookCountFormat`（`BigDecimal` 四舍五入换整数算，对拍）
- `Explain`、`SearchEngine`（网址编码要自己写，拿中文和符号对拍）
- `TtsModelPlans`、`recite/ModelPlans`、`KokoroConfigPlan`
- `UsagePing`（日期格式化换成手写）

留在安卓、不要转：`UpdateLogic`（苹果只能走商店更新）、`ZipExtract`、`IoUtil`、`NetState`、`StoreConfig`、`NoteTtsEngineFactory`、`ReadAloudPlayer`。

## 验收

BookCard、BookCount、Resume、Explain、UsagePing 全过；用旧数据样例核对 `Track`、位置表的读写。

## 交接

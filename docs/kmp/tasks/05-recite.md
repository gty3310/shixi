状态：待做
依赖：01

# 05 背诵比对

`recite/` 下：`Syllables`、`PinyinTable`、`PriorTable`、`ReciteData`、`ReciteAligner`、`ReciteJudge`（按此次序，后面的用前面的）。包名保持 `com.ti.songdu.recite`。

同目录的 `ModelPlans` 用到 JSON，归 08。`ReciteSession` 管录音，留在安卓。

## 注意

- 全是数字与字符串计算，`float`/`double` 不要混换，运算次序照抄，不然末位会不同。
- `JudgeHarness` 缺仓库外语料，`check_all.sh` 会跳过它，所以**这张单必须做对拍**：用 `daxue.json` 的真实句子，随机删字、换字、插字后，比对两边的对齐结果与分数。

## 验收

对拍至少 1 万句一致；`tools/check_all.sh` 全过。

## 交接

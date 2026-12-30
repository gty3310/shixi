状态：待做
依赖：04

# 07 导入文档的解析

`DocModel`、`DocImportError`、`DocSentenceSplitter`、`TtsSentenceChunker`、`DocParser`、`DocSegmenter`、`DocSummary`、`DocPack`、`DocText`、`DocImporter`。

## 注意

- `DocText` 要认 GB18030 和 Big5，共用代码里没有。用 `expect/actual`：安卓侧沿用 Java 的严格解码，苹果侧用系统的转码。认不出时的回退次序照旧。
- `DocPack` 用 SHA 摘要生成内容编号，**编号变了，用户导入过的书就会对不上记录**。摘要也用 `expect/actual`，拿固定文本对照旧编号。
- `DocParser` 正则多，做对拍：用不同编码、换行、标题写法的样本。

## 验收

DocHarness、DocBindHarness 全过；同一份文件新旧两版的内容编号与分句完全一致。

## 交接

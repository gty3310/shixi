状态：完成
依赖：无

# 01 骨架与遍数判定

- `shared/` 工程（Kotlin 2.4.21，安卓用的 jar ＋ iOS 两个目标），Gradle 自带启动器。
- 转好：`LoopMode`、`SentenceCoord`、`PassMonitor`、`ReadAloudPassFeed`。
- `tools/check_all.sh`：一条命令跑编译、全部 harness、单写检查。
- `tools/check_single_writer.sh` 现在也扫 `shared/src` 和 `.kt`。
- `build-manual.sh` 先打共用 jar，再一起编进 dex。改用固定版本的 R8 9.6.3，自带的 d8 不认新 Kotlin。

## 交接

- 对拍：新旧 `PassMonitor` 走 27 万步随机操作，事件与快照逐步一致；朗读接入层约 17 万步一致。
- harness 30 套通过，5 套缺仓库外数据跳过（`check_all.sh` 会列出来）。iOS 目标编过。
- `build-manual.sh` 用一次性假钥匙从头走到签名，流程通，最后按设计因指纹不符拒绝出包。**没出过正式签名包，也未经真机验收。**
- 安装包会因 Kotlin 运行库略微变大（代码部分压缩后约 1.3 MB）。

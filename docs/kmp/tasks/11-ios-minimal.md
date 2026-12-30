状态：待做
依赖：02 08 09，需要一台装了 Xcode 的 Mac

# 11 最小苹果版

目标：在所有者的 iPhone 上，能读《大学》、能听、听完一遍会记上。用来判断手感，不求全。

## 做什么

1. `shared` 产出给 Xcode 用的 framework。建 `ios/` 工程，外壳用 SwiftUI。
2. 阅读页：`WKWebView` 直接加载现有 `reader.html`。它通过名叫 `Bridge` 的对象和外面说话，方法清单见 `ReaderActivity.java` 里标了 `@JavascriptInterface` 的部分。用一小段 JS 把同名对象接到 `WKScriptMessageHandler`，不改网页。`macos/App/main.swift` 有同类写法可参考。
3. 播放：`AVPlayer`，后台播放、锁屏控制、变速。播放位置每 250 毫秒喂给 `PassMonitor.onSample`，拖动喂 `onSeek`，播完喂 `onTrackEnded`，切走喂 `onLeave`，事件交给共用的 `PassCounter`。
4. 音频由使用者从「文件」里选。**诵读录音不进仓库，也不进安装包。**

## 不做

悬浮窗（苹果不允许）、应用内更新、书库下载、AI、背诵。

## 验收

- 真机：锁屏继续播，听完一章今日遍数加一，拖到末尾不加，杀掉重开数字还在。
- 写下与安卓手感不同的地方，给所有者定界面路线。

## 交接

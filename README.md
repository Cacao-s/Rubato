# Rubato：我的心動節奏

用手機裡的音樂產生關卡的節奏遊戲。選一首喜歡的歌，Rubato 會自動排好節奏點；不滿意的地方，邊聽邊改。

- **用自己的歌玩**：從手機裡挑一首歌，選一段（最長 5 分鐘），自動分析並產生關卡，難度 1～100。
- **三種節奏點**：點擊、長按、畫線。一條判定線在橫向全畫面上下掃，線經過時按下。
- **自己改關卡**：邊播邊加減節奏，也可以整首一次調整；有復原、慢速播放、對齊拍子、試玩一小段。
- **分數與評級**：四級判定，滿分 1,000,000，評級從 C 到 S+。不會中途失敗，每首都能玩到最後。
- **兩套主題**：「星軌」和「初雪」，背景、節奏點、打擊音效整套換。
- **分享與備份**：把關卡傳給朋友，或匯出備份檔換手機。兩種檔案都不含音樂；關卡檔 Android 和 iPhone 互通。

內建一首示範歌曲，打開就能玩。介面有繁體中文和英文。

## 隱私

不用登入、沒有廣告，App 不連網路。音樂只在你的手機上讀取和分析，不會上傳。詳見[隱私權政策](https://cacao-s.github.io/Rubato/privacy/)。

## 安裝

iPhone、iPad 在 [App Store](https://apps.apple.com/tw/app/rubato-%E6%88%91%E7%9A%84%E5%BF%83%E5%8B%95%E7%AF%80%E5%A5%8F/id6851323568) 免費下載；Android 還沒有公開下載。

| | 需要 | 能用的音樂 | 進度 |
|---|---|---|---|
| Android | Android 8 以上的手機、平板 | MP3 | Google Play 內部測試 |
| iPhone、iPad | iOS 15 以上 | 「檔案」裡的 MP3、AAC、ALAC、WAV，和音樂資料庫裡沒有 DRM 的歌 | [App Store](https://apps.apple.com/tw/app/rubato-%E6%88%91%E7%9A%84%E5%BF%83%E5%8B%95%E7%AF%80%E5%A5%8F/id6851323568) |

Apple Music 訂閱的歌有 DRM，任何 App 都讀不到內容，不能拿來產生關卡。

## 開發

需要 Python 3。Mac 另外需要 [mise](https://mise.jdx.dev/)，JDK 17 和 XcodeGen 由它安裝。改 Android 要有 Android SDK，改 iOS 要有 Xcode 27 以上。Windows 只能做 Android：自己裝 JDK 17，並把下面的 `make` 換成 `.\make.ps1`。

```bash
make setup       # 準備 JDK、Android SDK、XcodeGen
make run         # 安裝到連線的 Android 裝置並啟動
make run-ios     # 裝到 iOS 模擬器並啟動
make check       # CI 會跑的全部檢查，push 前先跑
make             # 列出所有指令
```

在存有遊戲紀錄的手機上跑裝置測試，請用 `make test-device`：它另外裝一個測試版。直接跑 `connectedAndroidTest` 會移除手機上的 Rubato，遊戲和紀錄會一起消失。

| 目錄 | 內容 |
|---|---|
| [android/app/](android/app/) | Android App：畫面、音訊、AI 模型、資料庫（Kotlin、Jetpack Compose） |
| [android/core/](android/core/) | 不依賴 Android 的遊戲核心：判定、計分、音樂分析、產生節奏點 |
| [ios/Rubato/](ios/Rubato/) | iOS App 的畫面（Swift、SwiftUI）。`Rubato.xcodeproj` 由 XcodeGen 產生，不進版本控制 |
| [ios/Packages/](ios/Packages/) | iOS 的遊戲核心、音樂分析、Core ML 模型、音訊、繪圖、資料庫 |
| [shared/](shared/) | 兩個平台共用的資料庫 schema、翻譯，以及第三方授權 |
| [tools/](tools/) | 翻譯產生、CI、模型轉檔、圖示、主題素材、商店截圖、上傳金鑰 |
| [docs/](docs/) | 產品網站和隱私權政策，由 GitHub Pages 發布到 [cacao-s.github.io/Rubato](https://cacao-s.github.io/Rubato/) |

第三方套件、模型、字型和示範歌曲的授權在 [shared/licenses/](shared/licenses/)。

## 贊助

贊助完全自願，不會解鎖任何功能。除了 Ko-fi，也可以用 [USDT 或 BTC](https://linzeyan.github.io/zh-tw/support/)。

<a href="https://ko-fi.com/C7A32D2NFU"><img height="36" src="https://storage.ko-fi.com/cdn/kofi6.png?v=6" alt="Buy Me a Coffee at ko-fi.com"></a>

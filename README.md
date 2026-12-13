# realme UI 自訂工具 (LSPosed Module)

針對 realme UI / ColorOS 設計的輕量級 LSPosed 模組（Material 3 深色 LuckyTool 風格介面）。

## 功能一覽

### 設定（`com.android.settings`）
* **關於手機 Logo 替換**：支援選擇透明 PNG 圖片，或直接輸入文字生成帶微陰影的去背透明 PNG（白 / 黑 / 金），並可自由調整顯示高度（20~120 dp）。
* **卡片背景替換**：支援替換為靜態圖片或**靜音循環播放的影片**（透過內建 `MediaProvider` 串流，保留卡片圓角與 `CENTER_CROP` 滿版顯示）。
* **隱藏「發現新版本」按鈕**：隱藏關於手機卡片上的更新提示按鈕與文字。

### 系統桌面（`com.android.launcher`）
* **應用程式抽屜分身/工作分頁列 4 格顯示**：可自由開關。
* **長按應用選單新增「強制停止」**：可自由開關，點擊自動呼叫系統介面或 Root 強制停止該應用。

### 其他特性
* 接入官方 `libxposed:service`（v101.0.0）支援 `XposedService.requestScope` 作用域申請。
* 支援 Root 自動重啟對應作用域，並附帶一鍵重啟與跳轉「關於手機」按鈕。

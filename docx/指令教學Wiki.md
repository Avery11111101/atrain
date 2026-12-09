# atrain 指令教學 Wiki

> 本文件整理 `atrain`（v3.3.0）所有玩家與管理員指令、參數用法、權限節點與常見操作流程。  
> 主指令 `/train` 支援別名 `/tr` 與 `/火車`（以下範例統一使用 `/train` 或 `/tr`）。

---

## 目錄

1. [快速總覽：誰可以用什麼指令？](#1-快速總覽誰可以用什麼指令)
2. [一般玩家指令](#2-一般玩家指令)
3. [私人車站管理指令（站主／管理員）](#3-私人車站管理指令站主管理員)
4. [車站看板與 2×3 地圖繪指令](#4-車站看板與-23-地圖繪指令)
5. [線上路網圖與網頁編輯面板指令](#5-線上路網圖與網頁編輯面板指令)
6. [路線與管理員專用指令](#6-路線與管理員專用指令)
7. [權限節點對照表](#7-權限節點對照表)
8. [常見操作情境範例](#8-常見操作情境範例)

---

## 1. 快速總覽：誰可以用什麼指令？

| 對象 | 常用指令 | 說明 |
|------|----------|------|
| **一般玩家** | `/tr`、`/tr web`、`/tr returnlast`、`/lang` | 開啟搭車導覽介面、查路網圖網址、退回上一站、切換語言 |
| **站主**（`atrain.station.own`） | `/tr station ...`、`/tr sign ...` | 設定自己車站的公開/白名單、票價、英文站名與看板 |
| **管理員**（`atrain.admin`） | `/tr gui`、`/tr stops`、`/tr lines`、`/tr speed`、`/tr line ...`、`/tr editor`、`/tr apply`、`/tr update`、`/tr reload` | 全服站點/路線管理、網頁編輯套用、更新與重載 |

---

## 2. 一般玩家指令

### `/train` 或 `/train gui`
- **別名**：`/tr`、`/火車`
- **權限**：一般玩家預設為 `atrain.user`（開啟**玩家導覽選單**）；擁有 `atrain.gui` 或 `atrain.admin` 時開啟**管理員主選單**。
- **用途**：
  - 一般玩家：查詢最近車站、路線總覽、轉乘站與路徑規劃。
  - 管理員：管理站點、路線、軌道錄製、教學指南等。

### `/train web`
- **權限**：`atrain.user`（預設所有人可用）
- **用途**：顯示內建 Web 伺服器狀態，以及互動式 SVG 路網圖網址（`/` 與 `/map.svg`），點擊聊天室連結即可在瀏覽器開啟。

### `/train returnlast [cancel]`
- **權限**：無特殊限制（乘車中途下車觸發）
- **用途**：在路線行駛中途提早下車時，可透過提示或指令返回上一站；加上 `cancel` 可取消本次返回。

### `/train version`
- **權限**：無特殊限制
- **用途**：查看目前安裝的 `atrain` 版本、GitHub 最新版本狀態與對應版本的更新日誌。

### `/train help`
- **權限**：無特殊限制
- **用途**：在聊天室顯示指令說明清單。

### `/lang <語言代碼>`
- **權限**：無特殊限制
- **可用語言**：
  - `zh_TW`（繁體中文）
  - `zh_CN`（簡體中文）
  - `en_US`（English）
  - `ja_JP`（日本語）
- **範例**：`/lang zh_TW`

---

## 3. 私人車站管理指令（站主／管理員）

擁有 `atrain.station.own`（預設所有人皆有）的玩家可建立並管理自己的金磚車站；`atrain.station.edit` 與 `atrain.admin` 可管理全服所有車站。

### `/train station public <stopId> <true|false>`
- **用途**：切換車站為「公開存取」或「私人白名單」。
- **範例**：
  - `/tr station public my_home false` → 設為私人車站，僅白名單玩家與站主可搭車。
  - `/tr station public my_home true` → 開放所有玩家搭車。

### `/train station allow <stopId> <玩家名稱>`
- **用途**：將指定玩家加入私人車站白名單。
- **範例**：`/tr station allow my_home Steve`

### `/train station disallow <stopId> <玩家名稱>`
- **用途**：將指定玩家從私人車站白名單移除。
- **範例**：`/tr station disallow my_home Steve`

### `/train station fare <stopId> <free|flat|per_block> [金額]`
- **用途**：設定車站的票價模式與金額（需伺服器安裝 Vault 與經濟插件才實際扣款）。
- **計費模式**：
  - `free`：免費搭乘（不需填金額）
  - `flat`：單一固定票價
  - `per_block`：依該段路線距離按格計費
- **範例**：
  - `/tr station fare my_home free`
  - `/tr station fare my_home flat 50`
  - `/tr station fare my_home per_block 0.5`

### `/train station english <stopId> <英文站名|clear|->`
- **用途**：設定或清除車站的英文站名（顯示於 SVG / PNG 車站看板最下方；未設定時不顯示該欄位）。
- **範例**：
  - `/tr station english taipei Taipei Main Station`
  - `/tr station english taipei clear`

### `/train station info <stopId>`
- **用途**：查詢該車站的擁有者、公開/白名單狀態、票價設定與前後站資訊。

---

## 4. 車站看板與 2×3 地圖繪指令

需具備 `atrain.sign.edit`、`atrain.station.edit`、`atrain.station.own`（僅限自己的車站）或 `atrain.admin`。

### 告示牌快速建置（免指令）
1. 放置告示牌（Wall Sign / Standing Sign）。
2. 第 1 行輸入 `[atrain]` 或 `[車站]`。
3. 第 2 行輸入 `<stopId>`。
4. 第 3 行可選填方向：`auto`（預設）、`forward`（去程）或 `return`（回程）。

### `/train sign bind <stopId> [auto|forward|return]`
- **用途**：將準心正對著的告示牌綁定為指定站點的車站看板，依月台位置自動或手動決定去/回程顯示。
- **範例**：`/tr sign bind taipei auto`

### `/train sign unbind`
- **用途**：解除準心正對著的告示牌看板綁定。

### `/train sign refresh [stopId]`
- **用途**：重新整理所有車站告示牌，或只重新整理指定站點的告示牌。

### `/train sign image [stopId|auto|forward|return] [auto|forward|return|true|false|replace] [true|false|replace]`
- **別名**：`/train sign svg ...`
- **用途**：匯出 1000×500 SVG 看板檔案至 `plugins/atrain/signs-svg/`，並生成 `/sign/<stopId>.svg` 與 384×256 PNG（`/sign/<stopId>.png`）網址與 **ImageFrame** 2×3 地圖畫框指令。
- **參數說明**：
  - `<stopId>`：指定站點 ID；若省略或填 `auto`/`forward`/`return`，會自動搜尋玩家 32 格內最近的車站，並依所在月台自動判定去/回程。
  - 方向模式：`auto`（依站點月台距離自動判定）、`forward`（強制去程）、`return`（強制回程）。
  - 自動執行模式（可選）：
    - `false`（預設）：僅顯示網址與可點擊的 `/imageframe create <名稱> <PNG網址> 3 2 combined` 按鈕。
    - `true`：直接以玩家身份執行 `/imageframe create ... 3 2 combined`。
    - `replace`：若已存在同名地圖畫，自動刪除舊地圖畫後重建。
- **範例**：
  - `/tr sign image` → 自動偵測附近車站與月台方向，產出 SVG 與建議指令
  - `/tr sign image taipei return` → 產出台北站回程看板
  - `/tr sign image auto true` → 自動偵測附近車站並直接執行 ImageFrame 建立 2×3 地圖畫
  - `/tr sign image taipei forward replace` → 若同名地圖畫已存在則直接取代重建

---

## 5. 線上路網圖與網頁編輯面板指令

### `/train web`
- **權限**：`atrain.user`
- **用途**：顯示路網圖首頁與 `/map.svg` 網址。

### `/train web reload`
- **權限**：`atrain.admin`
- **用途**：清除並重新產生線上路網圖快取與看板資料。

### `/train editor`（或 `/train web editor`）
- **權限**：`atrain.admin`
- **用途**：取得網頁編輯面板網址（`/?tab=editor`）。
- **可編輯項目**：
  - 站點名稱、英文站名、停靠秒數、顯示路線、行駛秒數、白名單與票價
  - 路線最高速度（傳統物理模式）、站點順序、全線統一/依長度比例換算區間行駛秒數
  - **站點專屬 SVG 看板全元件即時編輯**（箭頭方向、月台名稱、顏色、中央方塊開關等）
  - 系統全域開關設定

### `/train apply <代碼>`
- **權限**：`atrain.admin`（支援玩家或伺服器終端機執行）
- **用途**：套用網頁編輯面板產生的 8 碼一次性變更代碼（有效期 15 分鐘），比照 `/lp editor` 權限驗證機制將網頁變更寫入伺服器並同步更新地圖與看板。
- **範例**：`/tr apply AB12CD34`

---

## 6. 路線與管理員專用指令

### `/train stops`
- **權限**：`atrain.gui`
- **用途**：直接開啟所有站點列表 GUI。

### `/train lines`
- **權限**：`atrain.gui`
- **用途**：直接開啟所有路線列表 GUI。

### `/train speed`
- **權限**：`atrain.speed.edit`
- **用途**：對準鐵軌正下方的「調速鑽石塊」開啟設定 GUI（作為蹲下右鍵無反應時的後備指令）。

### `/train line fare <lineId> <free|flat|per_block> [金額]`
- **權限**：`atrain.station.edit` 或 `atrain.admin`
- **用途**：批次設定整條路線所有站點的票價模式與金額。
- **範例**：
  - `/tr line fare red_line flat 30`
  - `/tr line fare red_line free`

### `/train update [check|download] [release|beta|auto]`
- **權限**：`atrain.admin`
- **用途**：向 GitHub Releases 檢查或下載最新插件版本，自動下載至 `plugins/` 並安全置換舊版 Jar。
- **範例**：
  - `/tr update check` → 檢查是否有新版
  - `/tr update download` → 自動下載最新版本（預設 `auto`）
  - `/tr update download release` → 下載最新正式版
  - `/tr update download beta` → 下載最新測試版

### `/train reload`
- **權限**：`atrain.admin`
- **用途**：重新載入 `config.yml`、站點/路線資料、語言檔與網頁地圖快取。

---

## 7. 權限節點對照表

| 權限節點 | 說明 | 預設 |
|----------|------|------|
| `atrain.user` | 使用 `/tr` 玩家導覽選單與 `/tr web` 查網址 | 所有人 (`true`) |
| `atrain.station.own` | 建立、管理自己的私人車站、白名單、票價與看板 | 所有人 (`true`) |
| `atrain.admin` | 管理員全權限（包含下列所有子權限） | OP |
| `atrain.gui` | 開啟 `/tr` 管理員主選單、`/tr stops`、`/tr lines` | OP |
| `atrain.station.edit` | 蹲下右鍵建立與編輯全服所有金磚站點、批次設定路線票價 | OP |
| `atrain.sign.edit` | 放置、綁定、編輯與刷新全服車站看板 | OP |
| `atrain.speed.edit` | 蹲下右鍵或 `/tr speed` 編輯調速鑽石塊 | OP |
| `atrain.cart.spawn` | 在站點鐵軌上右鍵召喚礦車 | OP |
| `atrain.block.break` | 拆除已註冊的金磚站點與調速鑽石塊 | OP |

> **小提醒**：一般生存伺服器若想讓玩家順利搭車，建議確認玩家群組擁有 `atrain.cart.spawn` 權限；若不希望一般玩家自建私人車站，可將 `atrain.station.own` 設為 `false`。

---

## 8. 常見操作情境範例

### 情境 A：用網頁面板快速調整全線行駛秒數與看板樣式
1. 管理員執行 `/tr editor`，點擊聊天室網址開啟網頁編輯面板。
2. 在「路線與區間時間」分頁調整各段秒數（或使用全線統一／依距離比例自動換算）。
3. 在「站點編輯」調整站點專屬看板（例如改箭頭方向、自訂月台標籤或色碼）。
4. 點擊「產生套用代碼」，複製網頁顯示的 `/tr apply <代碼>` 貼回遊戲內執行即可生效。

### 情境 B：在月台放置 ImageFrame 2×3 地圖繪看板
1. 確認伺服器已安裝 `ImageFrame` 插件且 `config.yml` 中 `web-map.enabled` 為 `true`。
2. 站在要布置看板的月台（去程或回程金磚旁），對著要放置的位置準備 3×2 個展示框。
3. 執行 `/tr sign image auto true`，插件會自動偵測最近站點與月台方向，並呼叫 `/imageframe create <名稱> <PNG網址> 3 2 combined` 建立 2×3 地圖畫。
4. 若已有同名地圖畫，可直接點擊聊天室中的 `[✔ 取代原本的]` 按鈕，或執行 `/tr sign image auto replace`。

### 情境 C：玩家開設收費私人車站
1. 玩家在金磚上方鋪鐵軌，蹲下右鍵建立站點。
2. 設為私人或開放：` /tr station public my_stop false`（私人）或 `true`（公開）。
3. 若設為私人，加入好友白名單：`/tr station allow my_stop FriendName`。
4. 設定票價（需 Vault）：`/tr station fare my_stop flat 20`，乘客上車時會自動扣款並將收益分潤給站主。

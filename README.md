# atrain

Minecraft 金磚站點插件 — **零指令**操作，蹲下右鍵即可設定站點資訊顯示。內建可選的**連結列車控速**：直線跑滿速、彎道與上下坡自動減速、相鄰礦車自動連結成一列並整列進站發車。

## 實機與介面預覽

| 2×3 地圖繪車站看板（搭配 ImageFrame） | 平滑導引乘車與即時到站倒數 |
|---|---|
| ![天空之城 2×3 車站看板](docx/images/signboard-ingame-2x3.png) | ![平滑導引乘車與到站倒數](docx/images/transit-actionbar-ride.png) |

| 網頁編輯面板：站點專屬 SVG 看板即時預覽與全元件覆寫 |
|---|
| ![網頁編輯面板站點看板編輯](docx/images/web-editor-signboard.png) |

## 功能

### 資訊顯示（核心）
- 站在 **金磚** 上，actionbar 顯示上一站 / 本站 / 下一站
- **鐵軌正下方放鑽石塊** = 調速方塊：礦車經過即加/減速（蹲下右鍵設定速度）
- 可設定 **重點站** 與 **行駛方向**（如：台北 → 南下）
- **管理員備註** 僅管理員可見
- 所有文字在站點 GUI 自行輸入，不依路線

### 連結列車控速與同站多玩家編組（預設開啟）
- 直線路段以 `settings.cart_speed` 全速巡航；**接近轉彎、上下坡、非直線**時自動降到 `settings.curve_speed`
- **同站多玩家列車編組連掛**：
  - 同站同向倒數期間，新玩家生車或進站時會自動掛載至待發車編組尾端（沿來車方向依序退後 `train-consist.car-spacing` 格，預設 `1.4` 格），確保礦車與玩家不重疊
  - 若剩餘發車倒數不足 `train-consist.min-couple-dwell-ticks`（預設 `40` ticks = 2 秒），自動補滿至少 2 秒緩衝時間
  - 單一編組預設最多 `4` 節（`train-consist.max-cars`），超過上限時自動轉由下一班車發車
- **雙模式一體控制**：平滑導引模式與一般物理模式皆支援整列同步加減速、轉彎、停靠與發車，車上乘客會同步看到停靠倒數提示
- **整列無人回收**：編組內部分玩家下車時，空車廂會保留並隨編組同步運行；直到整列所有車廂皆無玩家時，才統一取消任務並回收全部空車
- 想回歸純原版物理可設 `settings.train_control: false`

### 自動停車（可選，預設關閉）
- 在 `config.yml` 開啟 `settings.auto_stop: true` 後，礦車經過金磚站會自動停留
- 停留時間僅管理員可在 GUI 調整
- 與連結列車控速搭配時，觸發整列一起停靠與發車

### 線上 SVG 路線圖與網頁編輯面板（內建 Web 伺服器）
- 內建輕量級網頁路網伺服器（預設埠號 `8765`），無需額外架設網頁服務或依賴第三方地圖插件
- 瀏覽器開啟 `/` 即可檢視互動式 SVG 路網圖（支援縮放、拖曳、點擊站點查看詳情），並提供 `/map.svg` SVG 向量圖輸出
- **內建網頁編輯面板（`/?tab=editor` 或 `/train editor`）**：可調整站點名稱、英文站名、停靠秒數、顯示路線、行駛秒數、白名單與票價、路線最高速度與站點順序，並支援**站點專屬 SVG 看板全元件即時編輯**（箭頭方向、月台名稱、顏色與方塊開關等，預設為 `auto` 繼承模板）
- 採用類 `/lp editor` 權限驗證機制：網頁端編輯完成後產生一次性代碼，需由管理員在遊戲內或伺服器終端機執行 `/tr apply <代碼>` 才會寫入生效
- 站點或路線異動時自動更新地圖快取與實體看板

### 雙向車站看板系統（支援 SVG／ImageFrame 2×3 地圖繪）
- 放置告示牌並於第 1 行輸入 `[atrain]` 或 `[車站]`、第 2 行輸入站點 ID（第 3 行可選填 `auto` / `forward` / `return`），或使用指令綁定即可建立看板
- 依告示牌所在月台自動辨識去程與回程，即時顯示所屬路線、上一站、目前站別與下一站
- 右鍵點擊看板可查看站點上下站與票價資訊；站點資料變更時自動同步刷新看板內容
- **SVG／2×3 地圖繪車站看板（選配 ImageFrame）**：
  - 透過 `/train sign image <stopId> [forward|return]`（或 `svg`）匯出採用像素風字體（`DotGothic16`）的標準 1200×560 SVG 看板至 `plugins/atrain/signs-svg/`
  - 內建 Web 伺服器同步提供 `/sign/<stopId>.svg` 與 `/sign/<stopId>.png`（384×256 原生 2×3 地圖繪解析度），可搭配 **ImageFrame** 插件執行 `/imageframe create <名稱> <PNG網址> 3 2` 直接於月台布置 2×3 地圖畫框看板（可將自訂 `.ttf`/`.otf` 像素字體放至 `plugins/atrain/fonts/` 供 PNG 渲染使用）

### 玩家自訂車站與票價系統（選配 Vault）
- 具備 `atrain.station.own` 權限的玩家可建立並管理個人車站（受防破壞保護，僅站主與管理員可編輯拆除）
- 支援**公開存取**與**私人白名單**管制，可透過站點 GUI 或指令管理允許搭乘的玩家名單
- 支援三種計費模式：**免費**、**單一固定票價**、**依方塊距離計費**；搭配 Vault 與經濟插件時自動於乘車前扣款，並可設定將票價收益分潤給站主

## 安裝
./gradlew build
1. **Paper 26.3+**、**Java 25+**
2. 放入 `plugins/atrain-3.3.0.jar`（若需啟用票價扣款與站主分潤，請另行安裝 **Vault** 與經濟插件）
3. 重啟伺服器


## 快速開始（不需指令）

1. 金磚上方鋪鐵軌
2. **蹲下 + 右鍵** 金磚或鐵軌 → 開啟站點 GUI
3. 設定站名、上一站/下一站、重點站與方向
4. 旁邊放鑽石塊（可選）→ 站上即可看資訊
5. 放礦車上軌：直線跑滿速、彎道/坡道自動減速；多台相鄰會連成一列
6. （可選）開 `auto_stop` → 整列進站停靠、時間到自動發車

## 指令（管理員與玩家選用）

| 指令 | 說明 |
|------|------|
| `/train` / `/train gui` | 管理介面（一般玩家開啟導覽選單） |
| `/train stops` / `/train lines` | 站點／路線列表 |
| `/train speed` | 對準調速鑽石塊開啟設定介面 |
| `/train web [reload\|editor]` | 查詢線上路網圖/編輯面板網址，或清除重整地圖快取（`reload`/`editor` 限管理員） |
| `/train editor` | 取得網頁編輯面板網址（限管理員） |
| `/train apply <代碼>` | 套用網頁編輯面板產生的變更工作階段（限管理員或終端機） |
| `/train sign <bind\|unbind\|refresh\|image>` | 綁定、解除綁定、刷新告示牌或產生 SVG／ImageFrame 2×3 看板 |
| `/train station <public\|allow\|disallow\|fare\|english\|info>` | 設定車站公開/白名單存取、票價、英文站名與查詢車站資訊 |
| `/train line fare <lineId> <free\|flat\|per_block> [金額]` | 批次設定整條路線站點票價 |
| `/train version` | 查詢目前與最新版本及動態發布日誌 |
| `/train update [check\|download] [release\|beta\|auto]` | 檢查與下載最新版本（自動下載至 plugins 目錄並置換舊版 Jar） |
| `/train reload` | 重新載入（管理員） |
| `/lang <語言>` | 切換語言 |

完整指令參數與權限說明見 [docx/指令教學Wiki.md](docx/指令教學Wiki.md)。



## 權限

管理權限**預設僅 OP**；一般玩家預設擁有 `atrain.user` 與 `atrain.station.own` 權限。若要自訂身分組，請用 LuckPerms 授予對應節點。

| 權限 | 說明 | 預設 |
|------|------|------|
| `atrain.user` | 玩家使用 `/tr` 導覽介面、路線規劃、搭乘指引與查詢線上地圖網址 | 所有人 (`true`) |
| `atrain.station.own` | 玩家建立、編輯與管理自己的私人車站與看板 | 所有人 (`true`) |
| `atrain.admin` | 管理員全權（含下方所有子權限） | OP |
| `atrain.gui` | 開啟 `/train` 管理員主介面、站點/路線列表 | OP |
| `atrain.station.edit` | 蹲下右鍵編輯與管理全服所有金磚站點 | OP |
| `atrain.sign.edit` | 放置、綁定、編輯與刷新全服車站看板 | OP |
| `atrain.speed.edit` | 蹲下右鍵編輯調速鑽石塊 | OP |
| `atrain.cart.spawn` | 站點右鍵召喚礦車 | OP |
| `atrain.block.break` | 破壞已註冊的金磚站點與調速鑽石塊 | OP |

已註冊的**金磚**（站點）僅允許站點擁有者或具 `atrain.block.break`／`atrain.station.edit` 權限者拆除；**鑽石塊**（調速方塊）受 `atrain.block.break` 保護。

## 設定（`config.yml`）

| 項目 | 說明 | 預設 |
|------|------|------|
| `settings.station_display` | 資訊顯示開關 | `true` |
| `settings.train_control` | 連結列車控速總開關 | `true` |
| `settings.cart_speed` | 巡航滿速（越大越快） | `0.6` |
| `settings.curve_speed` | 彎道/上下坡/非直線減速上限 | `0.4` |
| `settings.train_max_cars` | 建議連結節數 | `4` |
| `settings.train_couple_distance` | 自動連結偵測距離 | `1.6` |
| `settings.auto_stop` | 自動停車開關 | `false` |
| `settings.default_dwell_time` | 新站停留（tick，auto_stop 開啟時） | `80`（4 秒） |
| `train-consist.enabled` | 同站多玩家列車編組連掛開關 | `true` |
| `train-consist.max-cars` | 單一編組最大車廂節數（超過轉下一班） | `4` |
| `train-consist.car-spacing` | 相鄰車廂沿軌跡間距（格） | `1.4` |
| `train-consist.min-couple-dwell-ticks` | 連掛後最小發車緩衝倒數（tick） | `40`（2 秒） |
| `hang_rail.enabled` | 懸浮軌道 | `false` |
| `web-map.enabled` | 內建線上 SVG 路線圖伺服器開關 | `true` |
| `web-map.host` | 網頁伺服器監聽位址 | `"0.0.0.0"` |
| `web-map.port` | 網頁伺服器埠號 | `8765` |
| `web-map.title` | 網頁路線圖標題 | `"Atrain 鐵路路線圖"` |
| `signboard.font-file` | 看板 PNG 優先使用的自訂字型檔名（置於 `plugins/atrain/fonts/`） | `""` |
| `signboard.font-family` | 看板首選字型名稱（套用於 SVG 與 PNG 系統字型搜尋） | `"DotGothic16"` |
| `signboard.svg-use-google-fonts` | SVG 是否載入 Google Fonts `DotGothic16` 樣式 | `true` |
| `economy.enabled` | 車資扣款與經濟系統整合開關 | `true` |
| `economy.pay-station-owner` | 私人車站票價收益自動存入站主帳戶 | `true` |

## 更新日誌

### v3.3.0
- **網頁編輯面板與路網圖全面升級**：新增扁平化網頁編輯面板（支援站點、路線區間行駛秒數統一/依距離比例換算、白名單與票價、全域設定）、站點專屬 SVG 看板全元件即時編輯，以及 `/tr apply <代碼>` 權限驗證機制；主頁 SVG 路網圖升級為互動式檢視器並加入標籤碰撞避讓與浮動圖例，同時統一看板去回程預設為「第一月台」並同步路線箭頭條顏色。
- **列車導引與月台居中停靠精準修復**：修正回程區間行駛秒數錯位讀取問題；確保單輛與多輛連結礦車在起點連掛及進站停靠時，整列編組正中間精準對齊該方向月台金磚區段中心，並修復跨區塊抵達時因目標區塊未載入導致未延伸月台並停在末端的問題。

### v3.2.0
- **看板指令與 ImageFrame 自動整合**：支援 `/tr sign image` 自動辨識去回程月台、補上 ImageFrame `combined` 參數，並支援自動執行建立與同名地圖畫一鍵取代流程。

### v3.1.0
- **車站看板 SVG／2×3 地圖繪與 ImageFrame 整合（PR #4）**：支援生成採用 `DotGothic16` 像素風字體的 1200×560 SVG 與 384×256 PNG 車站看板、新增 Web 端點 `/sign/<stopId>.svg` 與 `/sign/<stopId>.png`，以及 `/train sign image <stopId> [forward|return]` 指令。

### v3.0.0
- **線上 SVG 路線圖（內建 Web 伺服器）**：新增免外部地圖插件的輕量網頁路網伺服器（支援縮放、拖曳與站點詳情）、`/map.svg` 向量圖輸出、安全標頭防護與 `/train web [reload]` 指令。
- **雙向車站看板系統**：支援 `[atrain]` / `[車站]` 告示牌自動辨識去回程月台方向並即時同步刷新，新增 `/train sign <bind|unbind|refresh>` 指令。
- **玩家自訂車站與 Vault 票價系統**：新增 `atrain.station.own` 私人建站、公開／白名單存取控制、免費／固定／依距離三種計費模式、整線票價批次設定（`/train line fare` 與 GUI），以及站主分潤機制。
- **同站多玩家列車編組連掛**：支援同站同向倒數期間自動將新玩家掛載至編組尾端、雙向合併、雙模式同步加減速與停靠、整列無人自動回收，以及中途下車返回上一站機制。
- **導引列車與物理穩定性全面升級**：重構每 tick `RETAIN_PASSENGERS` 精準軌道導引與固定音調乘客循環音效、修復多人共乘回彈與 S 彎道卡住問題、延伸進站停靠至金磚最前端並鎖定駐留座標，並修復資安審計權限繞過與 NPE 風險。

### v2.1.1
- **新增線上 SVG 路線圖與內建 Web 伺服器**：提供互動式路網網頁、SVG 向量圖與 `/train web [reload]` 指令。
- **新增雙向車站看板系統**：支援 `[atrain]` / `[車站]` 告示牌快速綁定與 `/train sign <bind|unbind|refresh>`，自動辨識去回程月台並於資料存檔時同步更新。
- **新增玩家自訂車站與 Vault 票價系統**：支援 `atrain.station.own` 玩家建站、公開/私人白名單、免費/固定/依距離計費模式、站主分潤、站點 GUI 存取與票價設定，以及 `/train station <public|allow|disallow|fare|info>` 指令。

完整版本紀錄見 [docx/更新日誌.md](docx/更新日誌.md)。

## 玩家教學與 Wiki

- **線上 GitHub Wiki**：[atrain 官方 Wiki](https://github.com/Avery11111101/atrain/wiki)（包含 [快速上手](https://github.com/Avery11111101/atrain/wiki/Quick-Start)、[完整指令手冊](https://github.com/Avery11111101/atrain/wiki/Commands)、[網頁編輯器與車站看板](https://github.com/Avery11111101/atrain/wiki/Web-Editor-and-Signboards)、[權限與設定檔](https://github.com/Avery11111101/atrain/wiki/Permissions-and-Config)）
- **倉庫內文件**：[docx/玩家教學.md](docx/玩家教學.md)｜[docx/指令教學Wiki.md](docx/指令教學Wiki.md)
- **遊戲內查詢**：執行 `/train gui` → 點選「教學指南」

## 字型出處與授權聲明（SIL OFL 1.1）

本專案車站看板功能所使用／隨附之開源字型皆依據 **SIL Open Font License 1.1 (OFL-1.1)** 授權使用與分發（完整授權條文隨附於 [src/main/resources/fonts/OFL.txt](src/main/resources/fonts/OFL.txt)）：

- **DotGothic16** — Copyright 2020 The DotGothic16 Project Authors / Fontworks Inc.（[GitHub](https://github.com/fontworks-fonts/DotGothic16)｜[OFL-1.1 許可證](https://github.com/fontworks-fonts/DotGothic16?tab=OFL-1.1-1-ov-file#)）
- **Fusion Pixel Font（縫合像素字體，`fusion-pixel-12px-proportional-zh_tw.ttf`）** — Copyright (c) 2022, TakWolf（[GitHub](https://github.com/TakWolf/fusion-pixel-font)｜SIL OFL 1.1）

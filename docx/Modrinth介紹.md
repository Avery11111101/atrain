# atrain — 金磚站點與連結列車控速

## 摘要（貼到 Modrinth Summary，純文字單行）

atrain 是 Minecraft Paper 26.3 / 26.4+ 火車與礦車站點插件，支援金磚零指令建站、內建線上 SVG 路網圖與網頁編輯面板、2×3 車站看板、私人車站與 Vault 票價、多玩家列車編組連掛與平滑導引，適合鐵道 RPG 與生存伺服器

---

## 完整介紹（貼到 Modrinth Description）

在 Minecraft 伺服器裡打造有站名、方向、票價、車站看板與進出站儀式感的完整鐵道系統！不用背複雜指令，蹲下右鍵金磚就能建站、設定站點資訊；礦車能自動連結成列車、同站多玩家自動編組、進站精準居中停靠，還內建免外掛的線上 SVG 路網圖與網頁編輯面板。

atrain 是一款專為 Minecraft Paper 伺服器設計的火車與礦車站點插件，適合鐵道 RPG、城市生存、捷運模擬與觀光路線伺服器。

---

## 實機與介面預覽

### 月台 2×3 地圖繪車站看板（搭配 ImageFrame）
![天空之城 2×3 車站看板](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/signboard-ingame-2x3.png)

### 平滑導引乘車與即時到站倒數
![平滑導引乘車與到站倒數](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/transit-actionbar-ride.png)

### 網頁編輯面板：站點專屬 SVG 看板全元件即時編輯
![網頁編輯面板站點看板編輯](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/web-editor-signboard.png)

---

## 為什麼選 atrain？

- **零指令建站**：金磚 + 鐵軌，蹲下右鍵開 GUI 設定站名、英文站名、方向與多重點站互聯
- **內建線上 SVG 路網圖與網頁編輯面板**：免裝第三方地圖插件即可在瀏覽器檢視互動式路網圖，並透過網頁面板編輯站點、路線行駛秒數、白名單與專屬看板，再以 `/tr apply <代碼>` 安全套用
- **雙向車站看板與 2×3 地圖繪**：支援 `[atrain]`／`[車站]` 告示牌自動辨識去回程，亦可生成像素風 SVG 與 384×256 PNG（搭配 ImageFrame 一鍵建立 2×3 地圖畫框看板）
- **私人車站與 Vault 票價系統**：一般玩家可建立受保護的私人車站，支援公開／白名單管制，以及免費、固定票價、依距離計費與站主分潤
- **多玩家列車編組與居中停靠**：同站同向待發車時自動掛載新車並居中對齊月台金磚，支援平滑 S 型導引巡航與物理控速雙模式
- **A* 自動軌道錄製**：內建 A* 演算法瞬間完成兩站間最高十萬格的自動取徑，並支援手動跑圖錄製與 BlueMap 選配整合
- **多語言與線上更新**：支援繁中、簡中、英文、日文介面，並內建 `/train version` 與 `/train update` 雙軌線上更新

想回歸原版礦車物理？原版礦車不受插件接管，或關掉 `train_control` 與 `cinematic_transit` 即可。

---

## 環境需求

| 項目 | 版本 / 備註 |
|------|-------------|
| 伺服器 | Paper **26.3 / 26.4+** |
| Java | **25+** |
| 選配整合 | **Vault**（票價扣款與分潤）、**ImageFrame**（2×3 地圖繪看板）、**BlueMap**（3D 地圖標記） |

---

## 快速開始

1. 下載 `atrain-3.3.0.jar`，放入 `plugins/` 資料夾（若需票價或地圖畫看板，可一併安裝 Vault / ImageFrame）
2. 重啟伺服器
3. 金磚上方鋪鐵軌 → **蹲下 + 右鍵** 開啟站點 GUI
4. 設定站名、方向；旁邊可放鑽石塊作調速方塊（鐵軌正下方）
5. 執行 `/train` 建立路線並加入站點，開啟網頁編輯面板 `/train editor` 快速調整全線秒數與看板
6. 站在金磚上看站點資訊、右鍵鐵軌召車上車——同站多玩家自動編組，整列居中進站停靠與發車

---

## 核心功能一覽

### 站點資訊與導覽（金磚）
- ActionBar 即時顯示上一站／本站／下一站，依月台側自動反轉去回程
- 支援多重點站雙向互聯與 `/tr` 玩家導覽選單（最近站點、路徑規劃、自動下車轉乘指引）
- 支援自訂英文站名（顯示於車站看板）與管理員備註
- 已註冊金磚受保護，僅站主或具備權限者可編輯拆除

### 內建線上 SVG 路網圖與網頁編輯面板
- 內建輕量級 Web 伺服器（預設埠號 `8765`），瀏覽器開啟 `/` 即可檢視可縮放、拖曳、篩選路線與預覽看板的互動式 SVG 路網圖
- 網頁編輯面板（`/?tab=editor` 或 `/train editor`）支援站點、路線區間行駛秒數（含全線統一與依距離比例自動換算）、白名單／票價與**站點專屬 SVG 看板全元件即時編輯**
- 採 `/lp editor` 式一次性代碼驗證：需由管理員執行 `/tr apply <代碼>` 才會寫入生效

### 雙向車站看板系統（告示牌 + SVG／2×3 地圖繪）
- 放置告示牌輸入 `[atrain]` 或 `[車站]` 與站點 ID，或使用 `/train sign bind` 綁定，自動辨識去／回程月台並隨存檔即時刷新
- 內建 `/sign/<stopId>.svg` 與 `/sign/<stopId>.png`（384×256 原生 2×3 解析度），搭配 `/tr sign image auto true` 可自動偵測月台方向並呼叫 ImageFrame 建立 `3 2 combined` 地圖畫看板
- 隨附開源像素字型（SIL OFL 1.1），亦可在 `plugins/atrain/fonts/` 放入自訂字型

### 私人車站與 Vault 票價系統
- 具備 `atrain.station.own`（預設所有人）的玩家可建立個人車站，管理公開／私人白名單
- 支援**免費**、**固定票價（flat）**、**依距離計費（per_block）** 三種模式，並支援整條路線批次套用票價（`/train line fare`）
- 搭配 Vault 與經濟插件於上車及中途續乘時自動扣款，並可設定將票價收益分潤給站主

### 多玩家列車編組、居中停靠與軌道導引
- 同站同向倒數期間新玩家上車自動連掛至編組尾端（預設最多 4 節），自動補足發車緩衝時間
- 單輛與多輛連結列車皆精準計算整列中心點，對齊月台金磚區段正中間停靠（支援跨區塊未載入延遲精煉）
- 支援 A* 自動取徑（最高十萬格）與手動跑圖錄製，導引模式採平滑 S 型梯形巡航曲線；整列所有車廂皆無人時統一回收空車

### 調速方塊、懸浮軌道與 BlueMap 整合
- **調速鑽石塊**：放鐵軌正下方，蹲下右鍵或 `/train speed` 設定經過加減速
- **懸浮軌道**：可設定礦車在鐵欄杆等方塊下方或上方懸浮巡航
- **BlueMap（選配）**：自動同步站點標記（POI）與路線 3D 軌跡至 BlueMap

---

## 權限

管理權限預設僅 OP；一般玩家預設擁有 `atrain.user` 與 `atrain.station.own` 權限。

| 權限 | 說明 | 預設 |
|------|------|------|
| `atrain.user` | 使用 `/tr` 玩家導覽選單與 `/tr web` 查網址 | 所有人 |
| `atrain.station.own` | 建立與管理自己的私人車站、白名單、票價與看板 | 所有人 |
| `atrain.admin` | 管理員全權（含下方所有子權限） | OP |
| `atrain.gui` | 開啟 `/train` 管理介面、`/train stops`、`/train lines` | OP |
| `atrain.station.edit` | 蹲下右鍵編輯全服金磚站點、批次設定路線票價 | OP |
| `atrain.sign.edit` | 放置、綁定與刷新全服車站看板 | OP |
| `atrain.speed.edit` | 蹲下右鍵或 `/train speed` 編輯調速鑽石塊 | OP |
| `atrain.cart.spawn` | 站點右鍵召喚礦車 | OP |
| `atrain.block.break` | 拆除已註冊站點與調速方塊 | OP |

可用 LuckPerms 等插件開放 `atrain.cart.spawn` 等權限給一般玩家。

---

## 常用指令

| 指令 | 說明 |
|------|------|
| `/train` / `/train gui` | 開啟管理介面（一般玩家開啟導覽選單） |
| `/train stops` / `/train lines` | 開啟站點／路線列表 |
| `/train web [reload\|editor]` | 查詢線上路網圖網址、重整快取或取得編輯面板網址 |
| `/train apply <代碼>` | 套用網頁編輯面板產生的變更工作階段 |
| `/train sign <bind\|unbind\|refresh\|image>` | 綁定、解除綁定、刷新告示牌或產生 SVG／ImageFrame 2×3 看板 |
| `/train station <public\|allow\|disallow\|fare\|english\|info>` | 設定車站公開／白名單、票價、英文站名與查詢資訊 |
| `/train line fare <lineId> <free\|flat\|per_block> [金額]` | 批次設定整條路線站點票價 |
| `/train version` / `/train update` | 查詢版本日誌與檢查／下載最新插件版本 |
| `/train reload` | 重新載入設定與地圖快取 |
| `/lang <語言>` | 切換語言（`zh_TW`、`zh_CN`、`en_US`、`ja_JP`） |

---

## 相關連結

- [GitHub Wiki 首頁](https://github.com/Avery11111101/atrain/wiki)
- [完整指令手冊（Wiki）](https://github.com/Avery11111101/atrain/wiki/Commands)
- [快速上手與玩家指南（Wiki）](https://github.com/Avery11111101/atrain/wiki/Quick-Start)
- [網頁編輯器與車站看板教學（Wiki）](https://github.com/Avery11111101/atrain/wiki/Web-Editor-and-Signboards)
- [GitHub 專案與原始碼](https://github.com/Avery11111101/atrain)
- [版本更新紀錄（Releases）](https://github.com/Avery11111101/atrain/releases)

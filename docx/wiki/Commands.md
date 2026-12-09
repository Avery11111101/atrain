# 完整指令手冊

> 本頁整理 `atrain`（v3.3.0）所有玩家、站主與管理員指令。  
> 主指令 `/train` 支援別名 `/tr` 與 `/火車`。

---

## 1. 快速總覽

| 對象 | 常用指令 | 說明 |
|------|----------|------|
| **一般玩家** | `/tr`、`/tr web`、`/tr returnlast`、`/lang` | 開啟搭車導覽介面、查路網圖網址、退回上一站、切換語言 |
| **站主**（`atrain.station.own`） | `/tr station ...`、`/tr sign ...` | 設定自己車站的公開／白名單、票價、英文站名與看板 |
| **管理員**（`atrain.admin`） | `/tr gui`、`/tr stops`、`/tr lines`、`/tr speed`、`/tr line ...`、`/tr editor`、`/tr apply`、`/tr update`、`/tr reload` | 全服站點／路線管理、網頁編輯套用、更新與重載 |

---

## 2. 一般玩家指令

- **`/train` 或 `/train gui`**：一般玩家（`atrain.user`）開啟**玩家導覽選單**；管理員（`atrain.gui` / `atrain.admin`）開啟**管理員主選單**。
- **`/train web`**：顯示內建 Web 伺服器狀態與互動式 SVG 路網圖網址（`/` 與 `/map.svg`）。
- **`/train returnlast [cancel]`**：行駛中途提前下車時返回上一站；加上 `cancel` 可取消返回。
- **`/train version`**：查看目前安裝版本、GitHub 最新版本狀態與版本日誌。
- **`/train help`**：在聊天室顯示指令說明清單。
- **`/lang <語言代碼>`**：切換個人介面語言（支援 `zh_TW`、`zh_CN`、`en_US`、`ja_JP`）。

---

## 3. 私人車站管理指令（站主／管理員）

擁有 `atrain.station.own`（預設所有人）可管理自己的車站；`atrain.station.edit` / `atrain.admin` 可管理全服車站。

- **`/train station public <stopId> <true|false>`**：切換公開存取或私人白名單。
  - 範例：`/tr station public my_home false`
- **`/train station allow <stopId> <玩家名稱>`**：將玩家加入私人車站白名單。
  - 範例：`/tr station allow my_home Steve`
- **`/train station disallow <stopId> <玩家名稱>`**：將玩家移出私人車站白名單。
- **`/train station fare <stopId> <free|flat|per_block> [金額]`**：設定車站票價模式（需安裝 Vault）。
  - `free`：免費搭乘
  - `flat <金額>`：單一固定票價（如 `/tr station fare my_home flat 50`）
  - `per_block <單價>`：依路線距離按格計費（如 `/tr station fare my_home per_block 0.5`）
- **`/train station english <stopId> <英文站名|clear|->`**：設定或清除車站英文站名（顯示於車站看板最下方）。
  - 範例：`/tr station english taipei Taipei Main Station`
- **`/train station info <stopId>`**：查詢車站擁有者、公開／白名單狀態、票價與前後站資訊。

---

## 4. 車站看板與 2×3 地圖繪指令

需具備 `atrain.sign.edit`、`atrain.station.edit`、`atrain.station.own`（限自己的車站）或 `atrain.admin`。

- **`/train sign bind <stopId> [auto|forward|return]`**：將準心對準的告示牌綁定為車站看板（預設 `auto` 依月台自動判別去回程）。
- **`/train sign unbind`**：解除準心對準告示牌的綁定。
- **`/train sign refresh [stopId]`**：重新整理全部或指定站點的告示牌。
- **`/train sign image [stopId|auto|forward|return] [auto|forward|return|true|false|replace] [true|false|replace]`**（別名 `/train sign svg`）：
  - 匯出 SVG（`plugins/atrain/signs-svg/`）並產生 `/sign/<stopId>.svg` 與 384×256 PNG（`/sign/<stopId>.png`）。
  - 第三欄設為 `true` 可直接執行 ImageFrame 建立 `3 2 combined` 2×3 地圖畫；設為 `replace` 可直接覆蓋同名舊地圖畫。
  - 範例：`/tr sign image auto true`、`/tr sign image taipei return replace`

---

## 5. 線上路網圖與網頁編輯面板指令

- **`/train web`**：取得線上 SVG 路網圖網址。
- **`/train web reload`**（`atrain.admin`）：清除並重整線上路網圖與看板快取。
- **`/train editor` / `/train web editor`**（`atrain.admin`）：取得網頁編輯面板網址（`/?tab=editor`）。
- **`/train apply <代碼>`**（`atrain.admin`，支援終端機）：套用網頁編輯面板產生的 8 碼一次性變更代碼（有效期 15 分鐘）。

---

## 6. 路線與管理員專用指令

- **`/train stops`**（`atrain.gui`）：開啟站點列表 GUI。
- **`/train lines`**（`atrain.gui`）：開啟路線列表 GUI。
- **`/train speed`**（`atrain.speed.edit`）：對準鐵軌正下方「調速鑽石塊」開啟調速 GUI。
- **`/train line fare <lineId> <free|flat|per_block> [金額]`**（`atrain.station.edit` / `atrain.admin`）：批次設定整條路線所有站點的票價。
- **`/train update [check|download] [release|beta|auto]`**（`atrain.admin`）：向 GitHub Releases 檢查或自動下載最新 Jar 至 `plugins/`。
- **`/train reload`**（`atrain.admin`）：重新載入 `config.yml`、站點／路線資料、語言檔與網頁地圖快取。

---

## 🔗 相關頁面

- [[網頁編輯器與車站看板|Web-Editor-and-Signboards]]
- [[權限與設定檔|Permissions-and-Config]]

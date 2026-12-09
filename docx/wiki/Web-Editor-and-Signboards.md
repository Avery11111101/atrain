# 網頁編輯器與車站看板

`atrain` 內建輕量級 Web 伺服器（預設埠號 `8765`），不需要安裝 BlueMap 或 Dynmap 就能提供互動式 SVG 路網圖、網頁編輯面板，以及 2×3 像素風車站看板。

---

## 1. 內建線上 SVG 路網圖

- 執行 `/tr web` 即可取得瀏覽器連結（預設 `/` 與 `/map.svg`）。
- 支援縮放、拖曳、路線篩選、標籤碰撞避讓、浮動圖例，並可點擊站點即時預覽該站專屬看板與票價資訊。

---

## 2. 網頁編輯面板（`/tr editor` + `/tr apply`）

1. 管理員執行 `/tr editor`（或 `/tr web editor`），點擊聊天室連結開啟 `/?tab=editor`。
2. 可在網頁一次編輯以下項目：
   - **站點設定**：站名、英文站名、停靠秒數、顯示路線、白名單與票價
   - **路線與區間秒數**：站點順序、最高速度（物理模式），支援**全線統一秒數**或**依距離比例自動換算**
   - **站點專屬 SVG 看板全元件即時編輯**：箭頭方向、月台名稱、色彩與中央方塊開關等（預設 `auto` 繼承模板）
   - **全域開關設定**
3. 編輯完成後點擊「產生套用代碼」，回到遊戲內或伺服器終端機執行 `/tr apply <8碼代碼>`（15 分鐘內有效）即可安全寫入並同步更新所有看板。

![網頁編輯面板站點看板編輯](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/web-editor-signboard.png)

---

## 3. 雙向告示牌與 2×3 地圖繪車站看板

### 方法 A：傳統告示牌（免外部插件）
1. 在月台放置告示牌（Wall Sign / Standing Sign）。
2. 第 1 行輸入 `[atrain]` 或 `[車站]`。
3. 第 2 行輸入 `<stopId>`。
4. 第 3 行可選填 `auto`（預設自動依月台距離判別去回程）、`forward` 或 `return`。
5. 也可放置空白告示牌後，準心對準它執行 `/tr sign bind <stopId> [auto|forward|return]`。

### 方法 B：2×3 像素風地圖繪看板（搭配 ImageFrame）
1. 確認伺服器已安裝 **ImageFrame** 且 `config.yml` 中 `web-map.enabled` 為 `true`。
2. 在月台準備 3 寬 × 2 高的展示框牆面。
3. 站在該月台金磚旁執行 `/tr sign image auto true`：
   - 插件會自動偵測最近車站與去／回程月台方向。
   - 生成 `/sign/<stopId>.png`（384×256 原生 2×3 解析度）並自動呼叫 `/imageframe create <名稱> <PNG網址> 3 2 combined`。
4. 若需覆蓋同名舊地圖畫，可執行 `/tr sign image auto replace` 或直接點擊聊天室按鈕。

![天空之城 2×3 車站看板](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/signboard-ingame-2x3.png)

> **自訂字型**：插件隨附 `DotGothic16` 與 `Fusion Pixel Font`（SIL OFL 1.1），亦可在 `plugins/atrain/fonts/` 放入自訂 `.ttf`/`.otf` 字型並在 `config.yml` 設定 `signboard.font-file`。

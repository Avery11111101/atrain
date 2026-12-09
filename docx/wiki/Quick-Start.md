# 快速上手與玩家指南

本頁說明如何在伺服器快速建立金磚車站、設定路線與搭車，以及一般玩家／站主的常用操作。

---

## 1. 五分鐘快速建站（管理員／站主）

1. 下載 `atrain-3.3.0.jar` 放入 `plugins/` 資料夾並重啟伺服器（如需票價或地圖畫看板，可一併安裝 **Vault** 與 **ImageFrame**）。
2. 在地面放置 **金磚**，並在金磚正上方鋪設 **鐵軌**。
3. **蹲下 + 右鍵** 點擊金磚上的鐵軌（或金磚本身），開啟站點設定 GUI。
4. 設定 **站名**、**英文站名（選填）** 與 **方向**；若需要列車加減速，可在鐵軌正下方放置 **鑽石塊**（調速方塊）並蹲下右鍵調整速度。
5. 執行 `/train` 開啟管理選單建立路線並加入站點，再執行 `/train editor` 開啟網頁編輯面板快速設定行駛秒數與看板樣式。

---

## 2. 一般玩家如何搭車？

### 查看站點與導航
- 站在月台 **金磚** 上，畫面下方 ActionBar 會自動顯示 `上一站 | 本站 | 下一站`，並依月台所在方向自動切換去回程。
- 輸入 `/tr`（或 `/train`、`/火車`）可開啟 **玩家導覽選單**，支援查詢最近車站、路線總覽與路徑規劃。

### 上車、多人編組與到站提示
- 右鍵點擊站點鐵軌即可召喚礦車並上車（需具備 `atrain.cart.spawn` 權限）。
- 同站同向等待發車期間，其他玩家上車會自動連掛至列車尾端形成 **多節編組**，進站時整列正中間會精準對齊月台金磚停靠。
- 行駛途中 ActionBar 會即時顯示目的地與剩餘秒數；若中途提前下車，可使用 `/tr returnlast` 退回上一站。

![平滑導引乘車與到站倒數](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/transit-actionbar-ride.png)

---

## 3. 私人車站與票價設定（站主教學）

預設所有擁有 `atrain.station.own` 權限的玩家都可以建立並管理自己的私人車站：

1. **切換公開或私人白名單**：
   - 設為私人：`/tr station public <stopId> false`
   - 開放全員：`/tr station public <stopId> true`
   - 新增白名單好友：`/tr station allow <stopId> <玩家名稱>`
   - 移除白名單好友：`/tr station disallow <stopId> <玩家名稱>`
2. **設定票價（需 Vault 與經濟插件）**：
   - 免費搭乘：`/tr station fare <stopId> free`
   - 固定票價：`/tr station fare <stopId> flat 50`
   - 依距離計費：`/tr station fare <stopId> per_block 0.5`
   - 當 `economy.pay-station-owner` 為 `true` 時，乘客付費後票價收益會自動存入站主帳戶。

---

## 4. 延伸閱讀

- [[完整指令手冊|Commands]]
- [[網頁編輯器與車站看板|Web-Editor-and-Signboards]]
- [[權限與設定檔|Permissions-and-Config]]

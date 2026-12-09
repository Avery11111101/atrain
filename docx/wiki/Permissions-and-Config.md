# 權限與設定檔

本頁整理 `atrain` 所有權限節點與 `config.yml` 常用參數說明。

---

## 1. 權限節點對照表

| 權限節點 | 說明 | 預設 |
|----------|------|------|
| `atrain.user` | 使用 `/tr` 玩家導覽選單與 `/tr web` 查網址 | 所有人 (`true`) |
| `atrain.station.own` | 建立、管理自己的私人車站、白名單、票價與看板 | 所有人 (`true`) |
| `atrain.admin` | 管理員全權限（包含下方所有子權限） | OP |
| `atrain.gui` | 開啟 `/tr` 管理員主選單、`/tr stops`、`/tr lines` | OP |
| `atrain.station.edit` | 蹲下右鍵建立與編輯全服所有金磚站點、批次設定路線票價 | OP |
| `atrain.sign.edit` | 放置、綁定、編輯與刷新全服車站看板 | OP |
| `atrain.speed.edit` | 蹲下右鍵或 `/tr speed` 編輯調速鑽石塊 | OP |
| `atrain.cart.spawn` | 在站點鐵軌上右鍵召喚礦車 | OP |
| `atrain.block.break` | 拆除已註冊的金磚站點與調速方塊 | OP |

> **開服建議**：一般生存伺服器若想讓玩家右鍵召喚礦車搭車，請用 LuckPerms 等權限插件授予玩家群組 `atrain.cart.spawn`；若不開放玩家自建私人車站，可將 `atrain.station.own` 設為 `false`。

---

## 2. `config.yml` 重點參數

| 設定鍵 | 說明 | 預設值 |
|--------|------|--------|
| `settings.train_control` | 連結列車控速開關 | `true` |
| `settings.cart_speed` | 直線巡航速度（格/tick，原版為 `0.4`） | `1.5` |
| `settings.curve_speed` | 彎道／上下坡速度 | `0.4` |
| `settings.auto_stop` | 金磚自動停車開關 | `false` |
| `settings.language` | 預設語言（`zh_TW`、`zh_CN`、`en_US`、`ja_JP`） | `"zh_TW"` |
| `cinematic_transit.enabled` | 平滑軌道導引模式開關 | `true` |
| `train-consist.max-cars` | 單一編組最大車廂節數 | `4` |
| `train-consist.car-spacing` | 多節車廂前後間距（格） | `1.4` |
| `train-consist.min-couple-dwell-ticks` | 連掛後最小發車緩衝倒數（tick） | `40`（2 秒） |
| `hang_rail.enabled` | 懸浮軌道開關 | `false` |
| `web-map.enabled` | 內建線上 SVG 路線圖伺服器開關 | `true` |
| `web-map.host` | 網頁伺服器監聽位址 | `"0.0.0.0"` |
| `web-map.port` | 網頁伺服器埠號 | `8765` |
| `web-map.title` | 網頁路線圖標題 | `"Atrain 鐵路路線圖"` |
| `signboard.font-file` | 看板 PNG 優先使用的自訂字型檔名（置於 `plugins/atrain/fonts/`） | `""` |
| `signboard.font-family` | 看板首選字型名稱（套用於 SVG 與 PNG） | `"DotGothic16"` |
| `signboard.svg-use-google-fonts` | SVG 是否載入 Google Fonts `DotGothic16` | `true` |
| `economy.enabled` | 車資扣款與 Vault 經濟整合開關 | `true` |
| `economy.pay-station-owner` | 私人車站票價收益自動存入站主帳戶 | `true` |

---

## 🔗 相關頁面

- [[🏠 首頁|Home]]
- [[🚀 快速上手與玩家指南|Quick-Start]]
- [[📖 完整指令手冊|Commands]]

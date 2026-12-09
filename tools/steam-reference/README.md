# Steam 官方前端参照材料

`SteamPricing.kt` 里的定价与手续费规则是照抄 Valve 官方前端代码移植的。
**改定价逻辑前必须先核对官方实现**，否则很容易把规则写错。

## 本目录里有什么

| 文件 | 内容 |
|---|---|
| `bundle_urls.txt` | Steam 市场页与挂单页引用的 160 个前端 bundle 的完整 URL（公开地址） |
| `economy_common.js` | `ToValidMarketPrice`（价格下限）、`CalculateFee`（手续费）、`GetTotalWithFees`（买家支付总价）、`GetItemPriceFromTotal`（反解实收） |
| `marketselldialog.js` | 新版出售对话框：`ni`（取钱包下限）、`ri`/`ii`（价格夹取）、`oi`（含 fee_cap 封顶）、`$`（总价计算）、`ci`（反解） |
| `market.js` | 旧版市场页，`m_nMinPrice = 3 * wallet_market_minimum`（最低买家价） |
| `market_ui_english.json` | 官方文案：`MyListings_Tooltip_BuyerPrice = "This is the price the buyer pays."` 等 |

## Valve 源文件不入库

那四个 Valve 源文件**不随仓库分发**，只保留在本地开发环境：

- 开发机：`/workspace/SteamCardSeller-git/tools/steam-reference/`
- 手机存档：`Download/steam-reference/`

它们由 Valve 公开分发，但公开仓库转载仍属 redistribution。
收录它们的目的只是让定价改动有权威依据可查，不必对外分发。

## 怎么重新获取

四个文件都来自 Valve 公开分发的渠道，任何人都能下载：

- `economy_common.js` — Valve CDN：
  `https://community.steamstatic.com/public/javascript/economy_common.js`（gzip）
- 镜像（明文，行号与 CDN 版一致）：
  `https://raw.githubusercontent.com/SteamDatabase/SteamTracking/master/steamcommunity.com/public/javascript/economy_common.js`
- `marketselldialog.js`：
  `https://raw.githubusercontent.com/SteamDatabase/SteamTracking/master/steamcommunity.com/public/javascript/applications/community/marketselldialog~735ee4eaca.js`
- `market.js`：
  `https://raw.githubusercontent.com/SteamDatabase/SteamTracking/master/steamcommunity.com/public/javascript/market.js`
- `market_ui_english.json`：
  `https://raw.githubusercontent.com/SteamDatabase/SteamTracking/master/steamcommunity.com/public/javascript/applications/community/market_ui_english.json`

`bundle_urls.txt` 的生成方式：抓 `steamcommunity.com/market/` 与
`steamcommunity.com/market/listings/753/815370-Stone%20Axe` 两个页面的
`<script src>` 标签，取并集得到 160 条，URL 形如
`https://cdn.akamai.steamstatic.com/steamcommunity/public/ssr/<CHUNK>.js`（无查询参数）。
chunk 名由 Steam 构建哈希决定，会随 Steam 发版变化，失效时重新抓一遍即可。

## 已确认的规则（2026-12-09 核对）

- `sellitem` 的 `price` 参数 = **卖家实收**，不是买家支付总价。
- Steam 挂单页与手机确认页显示的「以 ¥X 出售」= **买家支付总价**。
- 手续费按**卖家实收**计算，5%（Steam）+ 10%（发行商），各自向下取整，
  且各自**不低于钱包的 `wallet_market_minimum`**。
- 人民币钱包下限为 **7 分** → 最低买家价 = 3 × 7 = **21 分**（¥0.21）。
- 目标价低于最低价时 Steam 服务端会拒绝，不会自动上调。

改完定价逻辑后跑 `tools/verify_pricing.py` 验证。

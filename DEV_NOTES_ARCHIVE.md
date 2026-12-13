# SteamCardSeller 开发积累（归档）

> 这份文件**不用于新会话读取**，只作存档。
> 精简后的核心记忆见 MEMORY.md。这里保留被砍掉的细节与历史记录。

---

## 一、项目基本路径

- GitHub：https://github.com/yuusongs/SteamCardSeller（账号 yuusongs）
- Git 克隆：`/workspace/SteamCardSeller-git`
- 构建镜像：`/storage/emulated/0/Download/SteamCardSeller`
- 构建环境：`/workspace/buildenv`（JDK 21、Gradle 8.9、Android SDK 34），**不要删**
- 交接文档：`PROJECT_STATUS.md`

## 二、版本演进历史

| 版本 | versionCode | 内容 |
|---|---|---|
| v1.0.0 | 1 | 首发 |
| v1.0.1~1.0.2 | 2~3 | 昵称修复、隐私文案 |
| v1.0.3 | 4 | 定价规则修正 |
| v1.0.4 | 5 | **已删除**，打开即闪退 |
| v1.0.5 | 6 | 修复闪退，移除 SteamID 显示 |
| v1.0.6 | 10 | 操作日志、库存缓存、走势图重做 |
| v1.0.7 | 11 | 修复上架被拒（请求头指纹）、走势图无数据 |
| v1.0.8 | 12 | 多币种、地区、钱包、头像更新入口 |
| v1.0.9 | 21 | 会话自动续期、登录流程修复、弹窗样式 |

## 三、已解决的历史问题（存档）

### 上架全部失败（v1.0.7 修复）

真因是**请求头指纹**：Steam 对「不像浏览器」的请求在入口直接返回 429。
实测同一 IP、同一 URL 连发 10 次：只带 User-Agent 时 10 次全 429，
补齐 `Accept-Encoding`、`Sec-Fetch-*`、`Connection` 后 10 次全 200。
**注意：`Accept-Encoding` 不能手工设置**，否则 OkHttp 不会自动解压响应。

### 扫码登录凭据不全

扫码完成后 Steam 连续跳转多次，`steamCountry` 等会话 Cookie 后到。
原实现在首次 `onPageFinished` 抓一次即保存，凭据不完整导致挂单被拒。

### 「切换账号 → 添加账号」返回栈（试错三次）

- ✗ `setResult` 不 `finish()` → 回调不触发
- ✗ `FLAG_ACTIVITY_REORDER_TO_FRONT` → 栈里两份 MainActivity
- ✓ `AccountSwitchActivity` 不 finish，普通 `startActivity` 新起实例（带 `EXTRA_START_ADD`）

### 其他界面坑

- 返回箭头：`ic_chevron` 朝右，新建 `ic_arrow_back` 后要**移除遗留的 `android:rotation="180"`**
- `minSdk 29` 后 AGP 默认 dex 未压缩（6MB→13MB），
  已加 `packaging { dex { useLegacyPackaging = true } }`
- debug 包与 release 签名不同，覆盖安装会提示签名冲突
- vivo 安装器会同时弹「安装成功」与「安装失败」，以应用内版本号为准

### 会话续期的边界（v1.0.9 实测）

- 不动授权时可持续续期
- **在 Steam 里取消设备授权会连带吊销 `steamRefresh_steam`**，
  续期返回 error 15 (AccessDenied)，必须重新登录

### Steam 接口细节

- `GET /market/userbillinginfo` **不存在，实测 404**
- 正确方式：`GET /market/actions?q=QueryUserBillingInfo&qp=[]`（登录态下可用）
- 钱包字段：`wallet_info.wallet_currency`、`wallet_balance`（单位分）、`wallet_country`
- `pricehistory` 必须带 `country` 与 `currency`，否则 400
- 货币编号：1 USD、2 GBP、3 EUR、8 JPY、18 UAH、23 CNY、29 HKD、30 TWD、16 KRW

### 登录错误码

5 密码错误、29 通用失败、63 账号不存在、65 验证码错误、
84 限流、87 登录节流、88 令牌码错误、89 令牌码过期、93 未绑令牌

### REA 逆向环境

- REA 7.1.0：`/workspace/rea/`，需独立 Node 26.15.0（`/workspace/buildenv/node26/`）
- JADX 引擎：`/workspace/rea/engines/jadx-mcp.jar`
- APK 走 `decode-android-resources` / `search-android-classes` 等命令族，`analyze` 对 APK 无效

# SteamCardSeller 项目交接文档

更新时间：2026-12-13

## 版本状态总览

| 版本 | versionCode | 状态 | 说明 |
|---|---|---|---|
| **v1.0.10** | 31 | **正式版（Latest）** | 新图标、在线状态配色、钱包隐藏、缓存有效期 |
| v1.0.9 | 21 | 历史 | 会话自动续期、登录流程修复、弹窗样式 |
| v1.0.8 | 12 | 历史 | 多币种、地区显示、钱包余额、头像更新入口 |
| v1.0.7 | 11 | 历史 | 修复上架被拒、扫码登录凭据不全、走势图无数据 |
| v1.0.6 | 10 | 历史 | 操作日志、库存缓存、走势图重做、登录页调整（**上架功能实际不可用**） |
| v1.0.6-beta 3 | 9 | 预发布 | 同 v1.0.6 内容 |
| v1.0.5 | 6 | 稳定版（历史） | 修复闪退，移除 SteamID 显示 |
| v1.0.4 | 5 | **已删除** | 打开即闪退，Release 已下线 |
| v1.0.3 | 4 | 历史 | 定价规则修正 |

- **tag 命名不含空格**（git 限制）：`v1.0.6-beta3`，但显示名与 versionName 是 `1.0.6-beta 3`
- 最低支持 **Android 10（minSdk 29）**：更低版本写下载目录需存储权限，与「不申请权限」的设计冲突

## v1.0.10 改动（2026-12-13）

### 图标

更换为蓝底卡牌+箭头图标。五档 mipmap + `drawable-nodpi` 的
`ic_launcher_foreground/background`（自适应图标）全部替换。

### 在线状态

- 数据来自资料页 XML 的 `<onlineState>`，与昵称头像同一次请求，无额外开销；
- **配色按 Steam 官方**：灰=离线、蓝=在线（含忙碌/离开）、绿=游戏中。
  此前写反了（在线=绿、游戏中=蓝）；
- 背景胶囊必须**同步着色**（`GradientDrawable` 动态生成）。
  此前只改文字颜色，底色仍是固定的 `bg_pill_green`，看上去就是没生效。

### 钱包隐藏

眼睛图标在「钱包」右侧。隐藏时显示 `••••`（不是空白，能看出有值）。
**只影响显示不改数据**：余额始终在 `Currency.walletBalanceCents` 更新，
隐藏期间刷新正常写入，取消隐藏即显示最新值。隐藏状态持久化。

### 库存缓存

加 30 分钟有效期 + 时间戳。超期直接丢弃；未超期也清掉已上架项的勾选
（未上架的保留）。拉取失败时标题明确标注「下方为上次数据」。

### 弹窗

- 确认弹窗（清空日志等）改用自定义布局 `dialog_confirm.xml`。
  **AlertDialog 标题模板的上方留白无法用 `dialogPreferredPadding` 调整**
  （该属性只作用于左右），所以「左右变窄、上下依旧很宽」；
- 免手动确认面板：ScrollView 改 `match_parent`，代码固定面板高度为屏幕 85%。
  此前用 `wrap_content` + 动态限高反复失败（`post` 测量时动画未结束，值为 0）。

### 网络异常文案

「IP 被限流」「请检查网络或重新登录」这类提示与真实原因无关，已删除。
改为直接说明「请确认已开启加速器或代理且节点可用」。

## v1.0.9 改动（2026-12-13）

### 会话自动续期（`SteamAuth.refreshSession`）

`steamLoginSecure` 有效期很短（社区共识约一天），浏览器与官方客户端每次访问时
在后台悄悄续期，所以用户感觉「一直在线」。本应用此前完全没有这一步，
Cookie 到期就直接失效——表现为**库存能拉**（steamId 在 URL 里，不需要登录），
但账单、上架全部 401。

- 登录时保存 `steamRefresh_steam`（约 180 天）。它在 `login.steampowered.com` 域下，
  与社区 Cookie 不同域，扫码时需单独从该域取；密码登录时由 `finalizelogin` 的
  **响应头 Set-Cookie** 下发——此前只读响应体、丢掉全部头，所以永远拿不到；
- 收到 401 时自动 `finalizelogin` 换新凭据，成功后静默替换并自动补刷库存；
- 两个坑（来自实测记录）：**cookie 值不能 URL 解码**；
  `finalizelogin` 的 `nonce` 必须传 **refresh JWT 本身**，不是 ajaxrefresh 返回的 nonce
  （传错稳定返回 `error 8`，提示会误导成「token 已被消费」）；
- `steamRefresh_steam` 的值可能是 `<id>%7C%7C<jwt>` 形式，只找 `||` 会失败，两种都认。

### 登录流程

- **修复「App 批准后无响应」**：显示验证码框后原先直接 `return`，不再轮询；
  而 Steam 同时把批准请求推到手机，用户批准后会话已可用，这边却没人接。
  现在显示输入框的同时继续轮询，两条路谁先成功用哪条；
- **等待窗口按时间而非次数**：原先 `repeat(100)`，间隔 8 秒时约 13 分钟就放弃。
  改为最长 30 分钟；
- **补交验证码不再取消会话**：原先用 `authJob.isActive` 判断，协程一结束就误判成
  「无会话」并重新登录，令牌粘贴后又被推一次批准请求，来回打转。改为只看 `credSession`；
- **登录方式记录**：不能用 `credSession != null` 判断（它在流程中被清空，清空后
  一律显示成「扫码」）。改为显式 `loginMethodLabel`，并额外记「完成途径=手机批准/验证码」；
- **错误码表**补 29(Fail)、63、65、84、87(AccountLoginDeniedThrottle)、88、89、93；
- 被限流时锁定按钮并倒数，避免反复点击延长封锁。

### 诊断记录

- 登录、切换账号全过程写日志；`applyAccount` 的 catch 原先完全静默，
  切换失败时用户只会看到「突然要重新登录」，现已记录；
- 脱敏规则补 `steamRefresh_steam`、`steamCountry`；
- 登录成功记录 `发起方式 / 完成途径 / 含续期凭据`；
  注意要查 `tokens.cookies` 而非成员变量 `cookies`（后者尚未赋值）。

### 界面

- 密码框增加显示/隐藏开关（`ic_eye_visible` / `ic_eye_hidden`），切换 inputType 后恢复光标；
- 「退出当前账号」「隐私条款」改用 `DarkDialog`（此前只有诊断页用了），
  退出按钮改红色；「清空诊断日志」加二次确认；
- 免手动确认说明弹窗：`ScrollView` 原为 `wrap_content`，内容超屏时被裁掉且无法滚动，
  改为按屏幕 82% 设上限、内容短时自适应。

## v1.0.8 改动（2026-12-11）

### 多币种（`SteamCurrency.kt` / `Currency` 对象）

此前价格请求硬编码 `country=CN&currency=23`，显示也硬编码 `¥`。
对非人民币账号，港区 `HK$ 1.50` 会被显示成 `¥ 1.50`——数字不变但含义全错。

- 新增 `CurrencyInfo` 与 `SteamCurrency`：47 种官方货币编号（取自 Steam 客户端 `Currency` 枚举），
  含中文地区名与默认符号；
- `Currency.format(cents)` 统一输出 `¥ 0.41` / `HK$ 1.50` / `€ 0.05`；
- `priceoverview` / `pricehistory` 改用 `${Currency.current.countryCode}` 与 `currencyId`；
- 走势图纵轴、气泡、列表、详情、上架日志中九处硬编码 `¥` 全部替换；
- 币种优先级：`QueryUserBillingInfo` 的 `wallet_currency` → 价格符号反推 → 人民币兜底；
- 拉取失败**不再 `Currency.reset()`**，沿用上次结果（曾导致界面上已显示的地区突然消失）。

### 地区与钱包

- 「我的」页昵称下方显示 `地区：中国（大陆）`，来自 `wallet_country`，换区后点更新会变；
- 库存页显示 `钱包 ¥ x.xx`，来自 `wallet_balance`（单位已是分）；
- `refreshWalletBalance()` 只读余额，`fetchBillingInfoOnly()` 只读地区，
  **两者互不写对方的字段**：库存页下拉不会改地区，「我的」页更新不会改余额。

### 账单接口（踩过的坑）

- `GET /market/userbillinginfo` **不存在，实测 404**。曾据搜索结果误用它，导致地区与钱包拉不到；
- 正确方式是官方前端那套：**POST** `/market/actions?q=QueryUserBillingInfo`，
  `input_json` 放在表单体里（不是 GET 拼接 `qp=[]`）；
- 当前实现先试 POST，再退回 GET，两条路径失败都会写诊断日志（含原始响应前 300 字）。

### 头像更新入口

- 头像底部常驻一条 `[↻ 点击更新]`（20dp，深色半透明），更新中变 `[↻ 更新中…]`；
- 点击 → 拉资料 + 地区（并行）→ 有变化则同步库存页 → 提示「更新完成」；
- 点击监听挂在外层 `FrameLayout`（`avatarUpdateTarget`），挂在内层 ImageView 会被遮罩吞掉点击。

### 其他修复

- `预计到手` 改为整数分累加，多张卡不再出现分位误差；
- 币种拉取改为**查价之前**完成，此前与查价并行，头几张卡可能按人民币算价。

### 已知未修复

- 二维码有效期偏短（曾出现「登录会话已过期，请刷新二维码重试」）。
- 自动确认**仍无真实成功记录**，v1.0.8 验证时未填令牌密钥，走的仍是手动确认。
- 非人民币账号的多币种逻辑**未在真机验证**（当前只有人民币账号）。

## v1.0.7 改动（2026-12-11）

**背景：v1.0.6 从未成功挂出过任何一张卡。** 所有上架请求都被 Steam 拒绝，
表现为 `HTTP 429` 或只回一句「您的物品在上架时出现问题」，重试与延长间隔全部无效。

### 根因与修复

- **请求头指纹**（`SteamApi.applyBrowserHeaders`）：Steam 对「不像浏览器」的请求在入口直接返回 429。
  实测同一 IP、同一 URL 连发 10 次：只带 User-Agent 时 10 次全 429，补齐
  `Accept-Encoding`（交回 OkHttp 管理，**不可手工设置**，否则响应不解压）、
  `Sec-Fetch-*`、`Connection` 后 10 次全 200。
- **扫码登录凭据不全**（`MainActivity.tryGrabCookies`）：扫码完成后 Steam 连续跳转多次，
  `steamCountry` 等会话 Cookie 后到。原实现在首次 `onPageFinished` 抓一次即保存，凭据不完整。
  改为每次都比对、内容更完整才覆盖保存，并调用 `CookieManager.flush()`。
- **密码登录凭据不全**（`SteamAuth.finalizeToCookies`）：原先只取第一个 `steamLoginSecure`，
  其余 `Set-Cookie` 全丢弃。改为收集全部并拼入 Cookie 头。
- **走势图无数据**（`SteamApi.fetchPriceHistory`）：请求缺 `country`/`currency` 参数，恒返回 400；
  另把 `[]` 识别为「该物品暂无成交记录」而非失败。
- **上架间隔**：4 秒/张 → 2 秒/张；确认限流后直接中止整批，不再逐张空转。

### 真机验证（2026-12-11 21:27）

扫码重新登录后一次通过：`上架成功 · Old Bear · 实收 29 分`、`上架成功 · Something Wrong · 实收 36 分`，
走势图返回 2018 / 3945 个采样点。**这是本项目首次真实挂单成功记录。**

### 已知未修复

- 二维码有效期偏短，出现过「登录会话已过期，请刷新二维码重试」（21:26:07），刷新后正常。
- 自动确认（免手动批量确认）**仍无真实成功记录**，本次验证时未填写令牌密钥，走的是手动确认。

## v1.0.6 改动（2026-12-10）

内容与 beta 3 相同，beta 阶段已验证完成，转为正式版发布。

### 新增

- **操作日志**：`点击 · xxx`、`界面 · 切换到 xxx`、`系统返回键 · 添加流程=true/false`。
  此前只记网络错误，页面跳转与用户操作全无痕迹，返回栈出问题只能靠猜代码。
- **库存缓存**（`InventoryCache.kt`）：冷启动先铺上次列表再刷新，解决空白数秒。
  按账号分文件存 `filesDir/inventory-<steamId>.json`。
- **走势图四档**：近一周/近一月/近一年/总览；周月到小时（`2026/11/26 4时`），年与总览到日（`2026/7/6`）。
  时间解析见 `parseSteamDate()`，Steam 原始格式是 `12月 10 2026 17: +0`。
- **走势图配色对齐 Steam**（依据 `js/7dDtq3s3.js`）：价格线 `green-7` 线宽 1.5、渐变 50%→0、
  成交量柱 `blue-9` 竖向渐变、左轴绿字右轴蓝字。
- **诊断异常摘要**：报告顶部汇总失败/崩溃/限流行，按 `[MM-dd HH:mm:ss]` 真正按时间倒序。

### 调整

- **登录页默认账号密码**，扫码改为点选。`resetToPasswordLogin()` 在 `showLogin()` 里调用。
- 二维码静区压到 1 个模块（`EncodeHintType.MARGIN`），尺寸 230→248dp。
- 导出改为保存到 `下载/SteamCardSeller诊断日志/`，经 MediaStore 写入，不弹分享面板。
- **启动即记录**（含启动崩溃），不再等隐私条款同意；崩溃或登录首次失败自动导出一份。
- 日志保留 24 小时，仅应用运行且写日志时清理。

### 修复

- 登录页返回会退出应用 → 改为新起 MainActivity 实例承载登录页，`finish()` 后回到切换账号页
- 上架失败卡仍勾选 → 取价失败自动 `selected = false`，总价判断改为「是否还有卡在等价格」
- 切换账号卡顿 → `CookieManager.removeAllCookies` 是同步 IO，挪到 `Dispatchers.IO`
- 返回箭头方向错 → `ic_arrow_back` 左向箭头，并从 5 个页面移除遗留的 `android:rotation="180"`
- 弹窗圆角外露灰块 → sheet 的 `windowBackground`/`colorBackground`/`backgroundTint` 置空

### 关于「切换账号 → 添加账号」的返回栈（踩坑记录）

这是本项目最难缠的一处，前三次尝试全部失败，供后来者避坑：

1. **不能只是 `setResult` 不 `finish`**：`setResult` 只写返回值，`onActivityResult` 永不触发，
   用户看到的是「点了没反应」。
2. **不能用 `REORDER_TO_FRONT`**：它把已有 MainActivity 重排到栈顶，栈里出现两份 MainActivity，
   按返回直接滑出应用。
3. **正确做法**：`AccountSwitchActivity` 不 finish，用普通 `startActivity` 新起一个 MainActivity 实例
   （带 `EXTRA_START_ADD`），它只负责登录界面；取消时 `finish()` 掉这个实例，
   栈下的切换账号页自然回到前台，而原 MainActivity 实例未被销毁，价格与勾选状态保留。

---

## v1.0.3（2026-12-09）

用户实测反馈的 5 个问题：

1. **挂出价与 Steam 确认页对不上**（实收 18 分时，应用显示 ¥0.20，Steam 显示 ¥0.32）。
   根因：手续费下限写死成 1 分。Steam 实际用钱包的 `wallet_market_minimum`（人民币为 **7 分**），
   所以 18 + 7 + 7 = 32 分。**`price` 参数传「卖家实收」本身是对的**，错的是手续费模型。
   已按 Steam 官方 `economy_common.js` 重写（`SteamPricing.kt`），并在登录后拉取
   `QueryUserBillingInfo` 与 `ajaxfeestructure` 取真实下限与费率。
2. **关于页的功能介绍整块删除**（用户不需要被介绍这是干什么的）。
3. **更新日志改为独立 Activity**，不再用 ViewFlipper 套页（原来左上角出现两个返回键）。
4. **移除「检查更新」入口**。GitHub 未认证 API 每 IP 每小时只有 60 次，
   国内共享出口 IP 极易触发限流，点一下就弹一次报错。`UpdateChecker.kt` 已删除。
5. **诊断日志改为默认开启**，但必须先同意隐私条款才开始记录。
   脱敏改为两层：先按当前账号的真实凭据值逐字替换（`Redactor.registerSecrets`），
   再用正则兜底。关闭时一并清除已存记录。

### Steam 定价规则备忘（重要，别再改错）

- `sellitem` 的 `price` 参数 = **卖家实收**，不是买家支付总价。六个开源实现一致。
- Steam 挂单页与手机确认页显示的「以 ¥X 出售」= **买家支付总价** = 实收 + Steam 费 + 发行商费。
- 手续费按**卖家实收**计算，两项各自向下取整，且各自**不低于钱包下限**。
- 人民币钱包下限 7 分 → 最低买家价 = 3 × 7 = 21 分（¥0.21）。
- 目标价低于最低价时会被服务端拒绝，必须先抬到 21 分。
- 校验脚本：`tools/verify_pricing.py`（含 18 → 32 的回归用例）。

## 当前版本

- 包名：`com.yuusongs.steamcardseller`（已从 `com.example.steamcardseller` 改名）
- GitHub：https://github.com/yuusongs/SteamCardSeller
- 签名证书 SHA-256：`e975b7cd8044f5020410b0f0f16d1fc3c1587c939fc9ea0c7c35fe2bde1cd26b`
- 发布权限：仅 `INTERNET`，无任何存储权限
- 最新正式版：`v1.0.7`（versionCode 11）
- 上一版：`v1.0.6`（versionCode 10）
- 构建参数：**必须加** `-Pandroid.aapt2FromMavenOverride=/workspace/buildenv/android-sdk/build-tools/34.0.0/aapt2`

## 本地路径

- Git 克隆：`/workspace/SteamCardSeller-git/`
- 本地构建镜像：`/storage/emulated/0/Download/SteamCardSeller/`
- 发布密钥：`/storage/emulated/0/Download/SteamCardSeller/keystore/steamcardseller-release.jks`
- 密钥密码：`/storage/emulated/0/Download/SteamCardSeller/keystore/password.txt`
- 发布 APK：`/workspace/SteamCardSeller-v1.0.7-release.apk`（SHA-256 `ed8b1a04a42625379f0cab1bc9770dd0945f13760359d8a77a419c483c089b0f`）
- 手机下载目录副本：`/storage/emulated/0/Download/SteamCardSeller-v1.0.7-release.apk`（同上 SHA-256）
- **历史版本包已清理**：`/workspace` 与 `Download` 只留当前正式版一份，旧包与调试标记包均已删除，需要时从 GitHub Release 重新下载
- 定价校验脚本：`tools/verify_pricing.py`（改定价逻辑后必须跑一遍）
- 昵称回归脚本：`tools/verify_nickname.py`（改昵称相关逻辑后必须跑一遍）

## Git 状态

- 远端 main 历史：`94c00b9`(v1.0.0) → `6afc80b`(交接文档) → `9929366`(v1.0.1) → `7a74470`(文档) → `a9045c6`(昵称修复) → `4a43931`/`9fb2d47`/`2ef736a`(隐私文案三轮) → `04c2e55`(v1.0.2) → v1.0.3 系列 → v1.0.4 → v1.0.5 → v1.0.6-beta1~3 → `37947d7`(v1.0.6 正式版) → `ac2984d`(v1.0.7) → `eeb4c8e`(v1.0.8) → `ea20924`(v1.0.9) → `f5193d3`(v1.0.10)
- **正确的工作分支是 `fresh-main`**，它与 `origin/main` 同步；本地 `main` 是重置前的旧指针，落后若干个提交，**不要用 `main` 提交**
- `backup-before-reset` 保留旧 v3.2.0 指针
- **提交前先 `git branch --show-current`**，若不是 `fresh-main` 立即切换
- v1.0.1 曾通过 PR #1 合并（squash），之后均为直接推 main

## v1.0.1 与 v1.0.2 修复内容（2026-12-09 代码审计发现）

**v1.0.2**

6. **昵称位显示成账户名**：Steam 的账户名（登录标识）与社区昵称（persona name）是两个概念，原实现三处回退链把账户名当昵称用。已移除全部账户名兜底；新增 `AccountStore.purgeAccountNameAsNickname()` 启动时清理存量脏数据，已装用户升级后自动恢复。同时修掉首次扫码登录时 `currentAccount` 为 null 导致昵称只落盘不入内存的问题。
7. **隐私条款重写**：改用书面体，主语统一为「该应用」，承诺前置并主动交代凭据必经 Steam 服务器；新增独立条款页（`PrivacyActivity`），条款正文抽到 `@string/privacy_body` 与首启弹窗共用。

**v1.0.1**

1. **自动确认此前必然失败**：原实现请求 `/mobileconf/multiconfirm`，该端点不存在（实测 HTTP 404）。已改为 POST `/mobileconf/multiajaxop`，并对齐官方客户端的 tag=accept / op=allow / m=react 取值与官方 User-Agent。同时只处理 type=3 的市场挂单确认（原实现会把交易确认一起批掉），并改用 Steam 服务器时间计算确认密钥。
2. **定价手续费算错**：原先按 1.15 一刀切反推实收，但 Steam 手续费是 5% + 10% **各自向下取整且各自最低 1 分**。导致「抢最低」在低价档实际挂出价等于当前最低价（抢不到），「最低价」模式有 5 个价格档实际挂出价高于目标价。已改为二分反解最大可行实收。
3. **价格解析浮点截断**：¥0.29 被解析成 28 分、¥1.13 被解析成 112 分。已改用 BigDecimal + HALF_UP。
4. **诊断报告无法导出**：用了 `Uri.fromFile`，Android 7+ 会抛 FileUriExposedException。已改用 FileProvider（新增 `res/xml/file_paths.xml` 与 manifest provider 声明）。
5. 上架接口 429 缺少退避重试（已补）；补充 LICENSE（Apache-2.0）。

## 当前已实现

- 原生 Steam 扫码登录、账号密码登录、令牌/邮箱验证码、Steam App 批准
- Steam 头像与昵称；头像失败时显示专用占位图，按账号缓存上次成功头像地址
- **离线时昵称不再退化为「Steam 玩家」**：优先用已缓存昵称，只有真正取到新昵称才覆盖缓存
- 普通卡/闪卡独立定价；单卡自定义挂出价，列表与预估实时同步
- 最低价、中位价、24h 销量；价格走势图、成交量、触摸十字准星
- 批量上架、进度面板、单张上架
- 免手动批量确认（identity_secret）
- Android Keystore + AES-256-GCM 加密存储，旧版明文凭据自动迁移；Keystore 异常降级为登录页而不崩溃
- 扫码登录二维码保持稳定，切后台返回不会换码
- 多账号保存、切换与添加；各账号凭据、令牌密钥和定价设置独立
- 更新日志（独立页面，风格与其他页面统一）
- **诊断报告**：**默认开启**，同意隐私条款后才记录；私有目录存储、保留 24 小时自动清理、写入前按当前账号真实凭据逐字脱敏、崩溃兜底、手动导出；关闭时一并清除已存记录
- **首启隐私说明弹窗**：含「同意并继续」「不同意并退出」两个明确按钮；诊断记录默认开启一事用高亮块醒目告知
- 两栏导航：库存 / 我的；头像昵称横向布局
- 关于页（更新日志 + 诊断报告 + 隐私条款 + 开源许可展开区 + 开源仓库链接）。**已移除功能介绍与检查更新入口**

## 与 GitHub 仓库的边界（v1.0.3 起）

- 仓库只留 `tools/steam-reference/bundle_urls.txt`（160 条公开 URL）与说明 README
- **Valve 官方前端源文件不入库**（`economy_common.js` / `marketselldialog.js` / `market.js` / `market_ui_english.json`）：
  公开仓库转载仍属 redistribution。
- 本地三处副本：`tools/steam-reference/`（开发用，git 忽略）、
  `/workspace/Steam官方前端完整存档/`（含 160 个 CDN bundle）、手机 `Download/Steam官方前端完整存档.zip`
- **改定价逻辑前必须先看官方实现**，这是判断改动对错的权威依据

## 构建环境

Debian proot 环境已配置好：

- JDK：`/usr/lib/jvm/java-21-openjdk-arm64`（目录名含 21，但**实际运行时为 OpenJDK 25**，
  构建已验证兼容；不要被目录名误导，以 `java -version` 输出为准）
- Gradle 8.9：`/workspace/buildenv/gradle-8.9`
- Android SDK 34：`/workspace/buildenv/android-sdk`
- Gradle 缓存：`/workspace/buildenv/gradle-home`

**正式签名构建命令**：

```bash
export JAVA_HOME=$(ls -d /usr/lib/jvm/java-21-openjdk-* | head -1)
export PATH=/workspace/buildenv/gradle-8.9/bin:$PATH
export GRADLE_USER_HOME=/workspace/buildenv/gradle-home
export SCS_STORE_PASSWORD="$(head -n1 /storage/emulated/0/Download/SteamCardSeller/keystore/password.txt | tr -d '\r\n')"
export SCS_KEY_PASSWORD="$SCS_STORE_PASSWORD"
cd /storage/emulated/0/Download/SteamCardSeller
gradle assembleRelease --no-daemon \
  -Pandroid.aapt2FromMavenOverride=/workspace/buildenv/android-sdk/build-tools/34.0.0/aapt2
```

**`-Pandroid.aapt2FromMavenOverride` 参数不可省略**：proot 环境下 AAPT2 daemon 起不来，
不带该参数会报 `Daemon startup failed`。

产物在 `app/build/outputs/apk/release/app-release.apk`。

不要删除 `/workspace/buildenv`。

## 签名

- 证书：`CN=yuusongs, OU=Yue Yang, O=Confidential, L=China, ST=Confidential, C=CN`
- SHA-256：`e975b7cd8044f5020410b0f0f16d1fc3c1587c939fc9ea0c7c35fe2bde1cd26b`
- 已启用 v1 / v2 / v3 三套签名方案
- **验证时必须带 `--min-sdk-version 23`**：

```bash
$ANDROID_HOME/build-tools/34.0.0/apksigner verify --min-sdk-version 23 --verbose app-release.apk
```

不带该参数时，apksigner 默认按设备可理解的最高版本校验，v2/v3 存在会跳过 v1，显示为 `false`，属于误判。

## 待办 / 可选升级

- README 缺少实机截图
- 当前仅支持 Steam 卡牌库存 `753/6`
- 尚未支持 CS2 物品 `730/2`
- 尚未内置代理设置，依赖系统 VPN / UU / Watt Toolkit
- 可增加网络诊断页，测试登录、库存、图片域名连通性
- **免手动批量确认仍未在真实挂单上跑通过一次**：接口端点问题已在 v1.0.1 修好，
  但至今没有一次真实挂单的成功记录。这是目前唯一未经实测的核心功能，建议用便宜卡验证。
  （v1.0.7 验证挂单时未填令牌密钥，走的是手动确认。）
- **v1.0.6 正式版的上架功能实际不可用**，v1.0.7 已修复并在真机验证通过（两张卡挂出成功）。
- **会话自动续期尚未在真实过期场景下验证**：代码与拿取凭据的链路已确认
  （日志出现「已获得长期续期凭据」），但真正的 401 续期要等 cookie 自然过期才触发。
- **账号密码登录在 v1.0.9 验证中两次返回错误码 29**（通用失败，通常为账号密码错误），
  该方式尚未完整跑通；扫码方式与手机批准已可用。
- 未实现会话续期：`refreshToken` 已加密保存，但目前只用于换取 Cookie，没有用它做静默续期；Cookie 失效后需重新登录
- 仓库没有 Gradle Wrapper（无 `gradlew`），构建需本机已装 Gradle 8.9

## 已完成（v1.0.0 时代遗留，已在 v1.0.1 解决）

- ~~项目自身 LICENSE 尚未选择~~ → 已选 Apache-2.0，仓库根目录 `LICENSE`
- ~~上架接口遇到 HTTP 429 缺少自动退避重试~~ → 已补（库存接口本来就有）

## 安全注意

- 不要在聊天中发送 identity_secret、steamLoginSecure、maFile、GitHub PAT、密钥密码
- **发布密钥必须备份到密码管理器**，丢了就无法给已安装用户发更新
- GitHub CLI 已设备授权，令牌保存在本机；可用 `gh auth logout` 撤销
- 推送和 Release 使用 Git/gh，不再依赖 GitHub MCP
- 上传大文件到 uploads.github.com 时网络易超时，用 `terminal_job` 后台跑并加重试

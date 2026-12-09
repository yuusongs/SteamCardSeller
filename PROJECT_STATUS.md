# SteamCardSeller 项目交接文档

更新时间：2026-12-09

## v1.0.3 已发布（2026-12-09）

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

- 版本：v1.0.3（versionCode 4），正式签名发布
- 包名：`com.yuusongs.steamcardseller`（**已从 `com.example.steamcardseller` 改名**）
- GitHub：https://github.com/yuusongs/SteamCardSeller
- Release：https://github.com/yuusongs/SteamCardSeller/releases/tag/v1.0.3
- 历史版本：v1.0.2、v1.0.1、v1.0.0，同一签名密钥，可覆盖升级
- 发布 APK：`/workspace/SteamCardSeller-v1.0.3-release.apk`（SHA-256 `0e84f9ed...7916d`）
- 手机下载目录副本：`/storage/emulated/0/Download/SteamCardSeller-v1.0.3-release.apk`

## 本地路径

- Git 克隆：`/workspace/SteamCardSeller-git/`
- 本地构建镜像：`/storage/emulated/0/Download/SteamCardSeller/`
- 发布密钥：`/storage/emulated/0/Download/SteamCardSeller/keystore/steamcardseller-release.jks`
- 密钥密码：`/storage/emulated/0/Download/SteamCardSeller/keystore/password.txt`
- 发布 APK：`/workspace/SteamCardSeller-v1.0.3-release.apk`（SHA-256 `0e84f9ed...7916d`）
- 手机下载目录副本：`/storage/emulated/0/Download/SteamCardSeller-v1.0.3-release.apk`
- 定价校验脚本：`tools/verify_pricing.py`（改定价逻辑后必须跑一遍）
- 昵称回归脚本：`tools/verify_nickname.py`（改昵称相关逻辑后必须跑一遍）

## Git 状态

- 远端 main 历史：`94c00b9`(v1.0.0) → `6afc80b`(交接文档) → `9929366`(v1.0.1) → `7a74470`(文档) → `a9045c6`(昵称修复) → `4a43931`/`9fb2d47`/`2ef736a`(隐私文案三轮) → `04c2e55`(v1.0.2) → v1.0.3 系列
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
- **免手动确认的端点问题已修好，但仍未在真实挂单上跑通过一次**，建议用便宜卡先验证一次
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

# SteamCardSeller 项目交接文档

更新时间：2026-12-09

## 当前版本

- 版本：v1.0.0（versionCode 1），正式签名发布
- 包名：`com.yuusongs.steamcardseller`（**已从 `com.example.steamcardseller` 改名**）
- GitHub：https://github.com/yuusongs/SteamCardSeller
- Release：https://github.com/yuusongs/SteamCardSeller/releases/tag/v1.0.0

## 本地路径

- Git 克隆：`/workspace/SteamCardSeller-git/`
- 本地构建镜像：`/storage/emulated/0/Download/SteamCardSeller/`
- 发布密钥：`/storage/emulated/0/Download/SteamCardSeller/keystore/steamcardseller-release.jks`
- 密钥密码：`/storage/emulated/0/Download/SteamCardSeller/keystore/password.txt`
- 发布 APK：`/workspace/SteamCardSeller-v1.0.0-release.apk`
- 源码 ZIP：`/workspace/SteamCardSeller-v1.0.0-source.zip`
- 手机下载目录副本：`/storage/emulated/0/Download/SteamCardSeller-v1.0.0-release.apk`

## Git 状态

- 远端 main **只有一个根提交** `94c00b9`，无父提交（v3.x 历史已重写）
- 本地分支：`fresh-main`（当前，与 origin/main 同步）、`main`（旧的 v3.2.0 指针）、`backup-before-reset`
- 旧的 v3.1.1 / v3.2.0 Release 已删除
- **本地分支名是 `fresh-main`，不是 `main`**，提交前用 `git branch --show-current` 确认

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
- GitHub 正式版更新检查、更新日志页
- **诊断报告**：私有目录存储、保留 24 小时自动清理、写入前脱敏、崩溃兜底、手动导出
- **首启隐私说明弹窗**：含「同意并继续」「不同意并退出」两个明确按钮
- 两栏导航：库存 / 我的；头像昵称横向布局
- 关于页（介绍 + 检查更新 + 更新日志 + 诊断 + 开源许可展开区）

## 构建环境

Debian proot 环境已配置好：

- JDK 21：`/usr/lib/jvm/java-21-openjdk-*`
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
gradle assembleRelease --no-daemon
```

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

- 项目自身 LICENSE 尚未选择（MIT / Apache-2.0 / GPL-3.0）
- README 缺少实机截图
- 当前仅支持 Steam 卡牌库存 `753/6`
- 尚未支持 CS2 物品 `730/2`
- 尚未内置代理设置，依赖系统 VPN / UU / Watt Toolkit
- 可增加网络诊断页，测试登录、库存、图片域名连通性
- 免手动确认未在真实挂单上跑通过一次，建议用便宜卡先验证
- 上架接口遇到 HTTP 429 缺少自动退避重试（库存接口已有）

## 安全注意

- 不要在聊天中发送 identity_secret、steamLoginSecure、maFile、GitHub PAT、密钥密码
- **发布密钥必须备份到密码管理器**，丢了就无法给已安装用户发更新
- GitHub CLI 已设备授权，令牌保存在本机；可用 `gh auth logout` 撤销
- 推送和 Release 使用 Git/gh，不再依赖 GitHub MCP
- 上传大文件到 uploads.github.com 时网络易超时，用 `terminal_job` 后台跑并加重试

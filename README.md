<p align="center">
  <img src="branding/zhizhang_icon_master.png" width="96" alt="知账图标" />
</p>

# 知账 (ZhiZhang · 原潮汐账本) · v3.8 全端安全版

> 一款隐私优先的智能个人记账系统：**Android 原生客户端（Kotlin + Jetpack Compose + 本地 llama.cpp JNI）** 与 **端到端加密 Web 云端工作台（Node.js 22 + SQLite + React + WebCrypto）** 协同运行。所有账本数据仅在手机或浏览器本地以 **PBKDF2-SHA256 + AES-256-GCM (`cx2:`)** 加密后同步，云端与管理员均无法读取明文账本内容。

## 实机效果截图（v3.5）

| 总览首页（极光潮汐主卡 + AI 状态徽章） | 流水明细（分组圆角 + 智能标签） | 问 AI（本地千问 / 规则直达） | 洞察分析（波浪比例 + 热力图） |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/v35-overview.png" width="210" /> | <img src="docs/screenshots/v35-transactions.png" width="210" /> | <img src="docs/screenshots/v35-ask-ai.png" width="210" /> | <img src="docs/screenshots/v35-insights.png" width="210" /> |

| 记一笔 & 自定义分类网格 | 新建自定义分类弹窗 | 多币种自动联网实时汇率 | 设置中心（Google M3 分组） |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/v35-add-custom.png" width="210" /> | <img src="docs/screenshots/v35-custom-category.png" width="210" /> | <img src="docs/screenshots/v35-currency-rates.png" width="210" /> | <img src="docs/screenshots/v35-settings.png" width="210" /> |

## v3.5 核心亮点

- **本地 Qwen3.5（`0.8B / 2B / 4B`）+ 原生 UTF-8 流式修复**：
  - 集成 `llama.cpp` JNI 原生推理（支持 `arm64-v8a` / `x86_64`），提供 `Qwen3.5-0.8B` / `2B` / `4B` 与 `Qwen3` GGUF 下载校验与国内镜像回退。
  - C++ 层新增跨 Token UTF-8 累积缓冲与 UTF-16 代理对直转（`consumeCompleteUtf8ToUtf16` + `NewString`），彻底解决多字节中文 / Emoji 分词乱码问题。
- **跨通知智能联想与 AI 自动确认**：
  - 支持 **60+ 银行 / 钱包 / 电商通知**自动抓取，新增中银香港（`BOCHK`）、BoC Pay+、AlipayHK、PayMe、八达通等港币/外币来源及微信 <-> 银行卡同笔精准去重。
  - **跨通知电商+扣款联想**：同一时间窗内的淘宝/京东/拼多多订单与微信/支付宝/银行扣款自动串联合成「平台 + 店铺 + 商品名 + 金额 + 分类」。
  - **全自动确认入账**：对话式记账/改分类与后台通知梳理统一由 AI / 本地规则引擎自动确认写入，消除繁琐人工确认弹窗。
- **自定义收支分类**：支持在「记一笔」界面一键点击 `➕ 自定义` 或在设置「自定义收支分类」页面新建/编辑/删除支出与收入分类（含自定义名称、Emoji 图标与主题色），并同步给本地千问 AI 分类与统计视图。
- **自动联网实时汇率换算**：支持 **22 种货币**，解锁账本后自动从公共 HTTPS 节点（ExchangeRate-API 主站 + jsDelivr / Cloudflare 镜像容灾）拉取实时人民币汇率，手动自定义汇率保持最高优先级。
- **创意总览顶部与全局丝滑动画**：极光多色渐变主卡搭配浮动光斑与动态 `Canvas` 潮汐波形、金额数字平滑滚动动画、Tab 方向性滑动渐变切换、叠加层弹性进出及 `ChaoxiCard` 弹簧高度形变，支持 Material You 动态取色、AMOLED 纯黑与「摇一摇隐藏金额」。

- **多语言国际化**：内置 **简体中文 / English / 日本語** 三语界面与桌面名称适配（支持设置页即时切换或跟随系统语言）。
- **端到端加密云同步与 Web 工作台（`cloud/` & Android `v3.8.0`）**：
  - 支持 **管理员 / 普通用户** 多账号体系、管理控制台配额与审计日志，且严格保持「账号认证归服务端、数据加密密钥永远留在本地」的零知识隔离。
  - 支持 **模式 2 零知识主密钥信封**：注册时本地自动生成数据主密钥与唯一离线恢复私钥（`ZZRK-...`），平时账号密码登录（及 2FA / Passkey）即可自动解封，忘记密码全网仅可通过恢复私钥找回。
  - **一个用户名对应唯一主账本 + 全自动双向同步**：Android 端 `v3.8.0` 已同步适配账号模式与私钥恢复；登录手机 App 后自动加密上传历史与新增流水（含通知自动抓账、记一笔、修改/删除与切回前台），Web 端每 5 秒自动拉取呈现并支持一键合并历史多库。
  - 支持 **WebAuthn Passkey（ES256 / RS256）**、**RFC 6238 TOTP 动态口令（2FA）**、HTTP 安全响应头 / CSP、登录与 Sync Token 防爆破冷却锁定、活跃设备会话下线及空闲自动锁屏清除本地口令缓存；详见 [云端服务文档](cloud/README.md)。
- **本地构建与签名打包**：

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
.\gradlew :app:testDebugUnitTest :app:assembleRelease --no-daemon
```

> Release 签名配置文件见密钥模板 `key.properties.example`（放在项目根目录或 `ChaoxiRelease/` / `记账APP密钥/` 文件夹中即可自动加载；私钥 `.jks` 与 `key.properties` 已加入 `.gitignore`，不会上传至 Git 仓库）。

## 文档索引

- [更新日志（CHANGELOG）](CHANGELOG.md)
- [最新版本改动与截图说明](docs/本次改动说明.md)
- [架构总览](docs/01-架构总览.md) · [通知到账单算法](docs/02-算法-通知到账单.md) · [问账本算法](docs/03-算法-问账本.md)
- [数据模型](docs/04-数据模型.md) · [本地模型与性能](docs/05-本地模型与性能.md) · [构建与验证](docs/06-开发-构建-验证.md)

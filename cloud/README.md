# 知账 (ZhiZhang) · 端到端加密云端服务与 Web 前端

## 架构说明

- **服务端 (`cloud/server/`)**：Node.js 22 + TypeScript + 内置 `node:sqlite`，单容器运行，同时托管静态 Web 前端与 `/api/v1` 密文同步接口。
- **Web 前端 (`cloud/web/`)**：React + TypeScript + Vite，使用浏览器原生 **WebCrypto API** 实现与 Android [VaultCipher.kt](../app/src/main/kotlin/com/aline/jier/jier/VaultCipher.kt) 完全一致的 `cx2:` 加解密格式（PBKDF2-HMAC-SHA256 × 210,000 + AES-256-GCM 128-bit Tag）。
- **零知识隐私**：所有金额、商户、分类、自定义分类与预算仅在手机或浏览器本地加密后再传输，云端只存储密文和版本元数据。

---

## 账号体系与安全特性

- **多角色账号体系**：支持初始化首位管理员账号、普通用户账号注册与管理后台（账本配额、快照上限、账号启停、安全审计日志），同时严格保证管理员与服务端无法解密任何用户的账本密文。
- **Passkey 与 TOTP 2FA**：支持绑定多枚 WebAuthn Passkey（ES256 / RS256）与 RFC 6238 动态口令（附 8 组一次性 SHA-256 恢复码）。
- **纵深安全防护**：
  - 统一注入 `CSP`、`X-Frame-Options: DENY`、`X-Content-Type-Options: nosniff`、`Referrer-Policy: no-referrer`、`Permissions-Policy` 与 HTTPS 下的 `HSTS`。
  - 滑动窗口限流与连续失败冷却（HTTP `429`）：覆盖 IP 认证/注册、账号密码、2FA 验证与 Sync Token 爆破尝试。
  - 活跃设备会话列表查看、单设备/批量下线，修改密码后自动吊销其他设备会话，以及前端可配置空闲自动锁屏（清除 `sessionStorage` 缓存口令）。

---

## 一键上云部署 (Docker Compose 或 Node + Caddy)

方式一：Docker Compose：

```bash
docker compose up -d --build
```

方式二：Linux + Node.js 22 + systemd + Caddy（推荐生产环境）：

```bash
# 1. 构建前后端
cd cloud/web && npm ci && npm run build
cd ../server && npm ci && npm run build

# 2. 使用 systemd 仅监听 127.0.0.1:8787（配合 Caddy 提供 HTTPS 与 X-Forwarded-Proto/IP）
HOST=127.0.0.1 PORT=8787 DATA_DIR=/var/lib/zhizhang WEB_DIST_DIR=/opt/zhizhang/cloud/web/dist node dist/index.js
```

服务默认监听 `8787` 端口：
- 健康检查：`GET http://your-server:8787/api/v1/health`
- 节点引导状态：`GET http://your-server:8787/api/v1/auth/bootstrap`
- Web 工作台：`https://your-domain/`

> [!IMPORTANT]
> **必须配置 HTTPS（Caddy / Nginx / Cloudflare）**：浏览器的 `window.crypto.subtle`（WebCrypto）和 **WebAuthn Passkey** 仅在 `https://` 或 `http://localhost` 环境下可用；公网通过 IP `http://` 打开 Web 端时浏览器会禁用本地加解密 API 与 Passkey。

### Caddy 极简 HTTPS 反向代理示例

```caddy
ledger.yourdomain.com {
    reverse_proxy 127.0.0.1:8787
}
```

---

## 本地开发调试

```bash
# 1. 启动后端同步服务 (默认 :8787)
cd cloud/server
npm install && npm run build && npm start

# 2. 启动前端热更新调试 (默认 :5173，自动代理 /api 到 :8787)
cd ../web
npm install && npm run dev
```

## 手机端与网页端互通方法

1. 打开手机 **知账** → **设置** → **云端加密同步（Web 端互通）**
2. 填写你的 HTTPS 地址、自定义 `Vault ID`（例如 `my-ledger`）和 `Sync Token`（4 位以上鉴权令牌）
3. 点击 **「加密推送并双向合并同步」**
4. 在浏览器打开同一域名，填入相同 `Vault ID`、`Sync Token` 与你的 **端到端加密口令** 即可实时解锁管理流水与图表。

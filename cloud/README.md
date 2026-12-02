# 知账 (ZhiZhang) · 端到端加密云端服务与 Web 前端

## 架构说明

- **服务端 (`cloud/server/`)**：Node.js 22 + TypeScript + 内置 `node:sqlite`，单容器运行，同时托管静态 Web 前端与 `/api/v1` 密文同步接口。
- **Web 前端 (`cloud/web/`)**：React + TypeScript + Vite，使用浏览器原生 **WebCrypto API** 实现与 Android [VaultCipher.kt](../app/src/main/kotlin/com/aline/jier/jier/VaultCipher.kt) 完全一致的 `cx2:` 加解密格式（PBKDF2-HMAC-SHA256 × 210,000 + AES-256-GCM 128-bit Tag）。
- **零知识隐私**：所有金额、商户、分类、自定义分类与预算仅在手机或浏览器本地加密后再传输，云端只存储密文和版本元数据。

---

## 一键上云部署 (Docker Compose)

在云服务器根目录拉取仓库后执行：

```bash
docker compose up -d --build
```

服务默认监听 `8787` 端口：
- 健康检查：`GET http://your-server:8787/api/v1/health`
- Web 工作台：`https://your-domain/`

> [!IMPORTANT]
> **必须配置 HTTPS（Nginx / Caddy / Cloudflare Tunnel）**：浏览器的 `window.crypto.subtle`（WebCrypto）仅在 `https://` 或 `http://localhost` 环境下可用；公网通过 IP `http://` 打开 Web 端时浏览器会禁用本地加解密 API。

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

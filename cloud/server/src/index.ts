import http from "node:http";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";

const PORT = Number(process.env.PORT || 8787);
const HOST = process.env.HOST || "0.0.0.0";
const DATA_DIR = path.resolve(process.env.DATA_DIR || "./data");
const STATIC_DIR = path.resolve(process.env.WEB_DIST_DIR || "../web/dist");
const DEFAULT_MAX_BODY_BYTES = Number(process.env.MAX_BODY_BYTES || 20 * 1024 * 1024);
const SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const SESSION_PREFIX = "zzs_";
const ALLOWED_ORIGIN = process.env.CORS_ORIGIN || "*";

fs.mkdirSync(DATA_DIR, { recursive: true });
const dbPath = path.join(DATA_DIR, "zhizhang-sync.db");
export const db = new DatabaseSync(dbPath);

db.exec(`
  PRAGMA journal_mode = WAL;
  CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    username TEXT UNIQUE NOT NULL,
    display_name TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'user',
    disabled INTEGER NOT NULL DEFAULT 0,
    pass_salt TEXT NOT NULL,
    pass_hash TEXT NOT NULL,
    default_vault_id TEXT NOT NULL,
    max_vaults INTEGER NOT NULL DEFAULT 5,
    max_snapshots INTEGER NOT NULL DEFAULT 20,
    created_at TEXT NOT NULL,
    last_login_at TEXT NOT NULL DEFAULT ''
  );
  CREATE TABLE IF NOT EXISTS sessions (
    token_hash TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    created_at TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS vaults (
    vault_id TEXT PRIMARY KEY,
    auth_salt TEXT NOT NULL,
    auth_hash TEXT NOT NULL,
    version INTEGER NOT NULL DEFAULT 1,
    format TEXT NOT NULL DEFAULT 'chaoxi.encrypted_backup.v2',
    updated_at TEXT NOT NULL,
    client_device TEXT NOT NULL DEFAULT '',
    entry_count INTEGER NOT NULL DEFAULT 0,
    checksum_sha256 TEXT NOT NULL DEFAULT '',
    cipher_text TEXT NOT NULL,
    owner_user_id TEXT NOT NULL DEFAULT '',
    cipher_bytes INTEGER NOT NULL DEFAULT 0
  );
  CREATE TABLE IF NOT EXISTS vault_snapshots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    vault_id TEXT NOT NULL,
    version INTEGER NOT NULL,
    updated_at TEXT NOT NULL,
    client_device TEXT NOT NULL DEFAULT '',
    entry_count INTEGER NOT NULL DEFAULT 0,
    checksum_sha256 TEXT NOT NULL DEFAULT '',
    cipher_text TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS system_settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS audit_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts TEXT NOT NULL,
    actor TEXT NOT NULL,
    action TEXT NOT NULL,
    target TEXT NOT NULL,
    detail TEXT NOT NULL DEFAULT ''
  );
  CREATE INDEX IF NOT EXISTS idx_snapshots_vault ON vault_snapshots(vault_id, version DESC);
  CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);
`);

function ensureColumn(table: string, col: string, ddl: string): void {
  const cols = db.prepare(`PRAGMA table_info(${table})`).all() as Array<{ name: string }>;
  if (!cols.some((c) => c.name === col)) {
    db.exec(`ALTER TABLE ${table} ADD COLUMN ${ddl}`);
  }
}

ensureColumn("vaults", "owner_user_id", "owner_user_id TEXT NOT NULL DEFAULT ''");
ensureColumn("vaults", "cipher_bytes", "cipher_bytes INTEGER NOT NULL DEFAULT 0");
db.exec("CREATE INDEX IF NOT EXISTS idx_vaults_owner ON vaults(owner_user_id);");

const defaultSettings: Array<[string, string]> = [
  ["allowSelfRegistration", "true"],
  ["autoDiscoverNewVaults", "true"],
  ["maxUploadMb", String(Math.max(1, Math.round(DEFAULT_MAX_BODY_BYTES / (1024 * 1024))))],
];
const stmtSeedSetting = db.prepare("INSERT OR IGNORE INTO system_settings (key, value) VALUES (?, ?)");
for (const [k, v] of defaultSettings) stmtSeedSetting.run(k, v);

type UserRole = "admin" | "user";

interface UserRow {
  id: string;
  username: string;
  display_name: string;
  role: UserRole;
  disabled: number;
  pass_salt: string;
  pass_hash: string;
  default_vault_id: string;
  max_vaults: number;
  max_snapshots: number;
  created_at: string;
  last_login_at: string;
}

interface VaultRow {
  vault_id: string;
  auth_salt: string;
  auth_hash: string;
  version: number;
  format: string;
  updated_at: string;
  client_device: string;
  entry_count: number;
  checksum_sha256: string;
  cipher_text: string;
  owner_user_id: string;
  cipher_bytes: number;
}

const MIME_TYPES: Record<string, string> = {
  ".html": "text/html; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".ico": "image/x-icon",
  ".woff2": "font/woff2",
};

function setCorsHeaders(res: http.ServerResponse): void {
  res.setHeader("Access-Control-Allow-Origin", ALLOWED_ORIGIN);
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
}

function sendJson(res: http.ServerResponse, status: number, body: unknown): void {
  setCorsHeaders(res);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
  });
  res.end(JSON.stringify(body));
}

function hashSecret(secret: string, saltHex: string): Buffer {
  return crypto.scryptSync(secret, Buffer.from(saltHex, "hex"), 32);
}

function timingSafeEq(a: Buffer, b: Buffer): boolean {
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function verifyToken(token: string, saltHex: string, expectedHex: string): boolean {
  const actual = hashSecret(token, saltHex);
  const expected = Buffer.from(expectedHex, "hex");
  return timingSafeEq(actual, expected);
}

function sha256Hex(raw: string): string {
  return crypto.createHash("sha256").update(raw).digest("hex");
}

function extractBearerToken(req: http.IncomingMessage): string {
  const raw = req.headers.authorization || "";
  return raw.toLowerCase().startsWith("bearer ") ? raw.slice(7).trim() : "";
}

function isValidVaultId(id: string): boolean {
  return /^[a-zA-Z0-9._-]{3,64}$/.test(id);
}

function isValidUsername(name: string): boolean {
  return /^[a-zA-Z0-9._-]{3,32}$/.test(name);
}

function getSystemSettings() {
  const rows = db.prepare("SELECT key, value FROM system_settings").all() as Array<{ key: string; value: string }>;
  const map = new Map(rows.map((r) => [r.key, r.value]));
  return {
    allowSelfRegistration: map.get("allowSelfRegistration") !== "false",
    autoDiscoverNewVaults: map.get("autoDiscoverNewVaults") !== "false",
    maxUploadMb: Math.max(1, Math.min(100, Number(map.get("maxUploadMb") || "20") || 20)),
  };
}

function readJsonBody(req: http.IncomingMessage, maxBytes = DEFAULT_MAX_BODY_BYTES): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let total = 0;
    req.on("data", (chunk: Buffer) => {
      total += chunk.length;
      if (total > maxBytes) {
        req.destroy();
        reject(new Error("Payload too large"));
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      try {
        const text = Buffer.concat(chunks).toString("utf-8").trim();
        resolve(text ? (JSON.parse(text) as Record<string, unknown>) : {});
      } catch {
        reject(new Error("Invalid JSON body"));
      }
    });
    req.on("error", reject);
  });
}

function writeAudit(actor: string, action: string, target: string, detail = ""): void {
  db.prepare("INSERT INTO audit_logs (ts, actor, action, target, detail) VALUES (?, ?, ?, ?, ?)").run(
    new Date().toISOString(),
    actor.slice(0, 64),
    action.slice(0, 64),
    target.slice(0, 128),
    detail.slice(0, 256),
  );
  db.prepare("DELETE FROM audit_logs WHERE id NOT IN (SELECT id FROM audit_logs ORDER BY id DESC LIMIT 300)").run();
}

function sanitizeUser(u: UserRow) {
  return {
    id: u.id,
    username: u.username,
    displayName: u.display_name,
    role: u.role,
    disabled: Boolean(u.disabled),
    defaultVaultId: u.default_vault_id,
    maxVaults: u.max_vaults,
    maxSnapshots: u.max_snapshots,
    createdAt: u.created_at,
    lastLoginAt: u.last_login_at,
  };
}

function formatVaultMeta(row: VaultRow, ownerUsername = "") {
  return {
    vaultId: row.vault_id,
    ownerUserId: row.owner_user_id,
    ownerUsername,
    version: row.version,
    format: row.format,
    updatedAt: row.updated_at,
    clientDevice: row.client_device,
    entryCount: row.entry_count,
    cipherBytes: row.cipher_bytes || Buffer.byteLength(row.cipher_text, "utf-8"),
    checksumSha256: row.checksum_sha256,
  };
}

function formatVaultResponse(row: VaultRow) {
  return {
    vaultId: row.vault_id,
    version: row.version,
    format: row.format,
    updatedAt: row.updated_at,
    clientDevice: row.client_device,
    entryCount: row.entry_count,
    checksumSha256: row.checksum_sha256,
    cipherText: row.cipher_text,
  };
}

function issueSession(userId: string): string {
  const token = SESSION_PREFIX + crypto.randomBytes(24).toString("hex");
  const now = new Date();
  const expiresAt = new Date(now.getTime() + SESSION_TTL_MS).toISOString();
  db.prepare("INSERT INTO sessions (token_hash, user_id, expires_at, created_at) VALUES (?, ?, ?, ?)").run(
    sha256Hex(token),
    userId,
    expiresAt,
    now.toISOString(),
  );
  db.prepare("UPDATE users SET last_login_at = ? WHERE id = ?").run(now.toISOString(), userId);
  return token;
}

type ResolvedAuth =
  | { kind: "none" }
  | { kind: "session"; user: UserRow; tokenHash: string }
  | { kind: "sync_token"; token: string };

function resolveAuth(req: http.IncomingMessage): ResolvedAuth {
  const token = extractBearerToken(req);
  if (!token) return { kind: "none" };
  if (token.startsWith(SESSION_PREFIX)) {
    const tokenHash = sha256Hex(token);
    const row = db
      .prepare(
        `SELECT u.*, s.expires_at FROM sessions s
         JOIN users u ON u.id = s.user_id
         WHERE s.token_hash = ?`,
      )
      .get(tokenHash) as (UserRow & { expires_at: string }) | undefined;
    if (!row) return { kind: "none" };
    if (Date.parse(row.expires_at) < Date.now()) {
      db.prepare("DELETE FROM sessions WHERE token_hash = ?").run(tokenHash);
      return { kind: "none" };
    }
    if (row.disabled) return { kind: "none" };
    return { kind: "session", user: row, tokenHash };
  }
  return { kind: "sync_token", token };
}

function createUserRecord(params: {
  username: string;
  displayName?: string;
  password: string;
  role: UserRole;
  defaultVaultId?: string;
  maxVaults?: number;
  maxSnapshots?: number;
}): UserRow {
  const username = params.username.trim();
  if (!isValidUsername(username)) {
    throw new Error("用户名需为 3-32 位字母、数字或 . _ -");
  }
  if (params.password.length < 6) {
    throw new Error("登录密码至少需要 6 位");
  }
  const existing = db.prepare("SELECT id FROM users WHERE lower(username) = lower(?)").get(username);
  if (existing) {
    throw new Error("用户名已被占用");
  }
  const id = crypto.randomUUID();
  const salt = crypto.randomBytes(16).toString("hex");
  const hash = hashSecret(params.password, salt).toString("hex");
  const baseVault = (params.defaultVaultId || `u-${username.toLowerCase()}`).replace(/[^a-zA-Z0-9._-]/g, "-").slice(0, 64);
  const defaultVaultId = baseVault.length >= 3 ? baseVault : `u-${id.slice(0, 8)}`;
  const now = new Date().toISOString();
  db.prepare(
    `INSERT INTO users (id, username, display_name, role, disabled, pass_salt, pass_hash, default_vault_id, max_vaults, max_snapshots, created_at)
     VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?)`,
  ).run(
    id,
    username,
    (params.displayName || username).trim().slice(0, 40),
    params.role,
    salt,
    hash,
    defaultVaultId,
    params.maxVaults ?? (params.role === "admin" ? 20 : 5),
    params.maxSnapshots ?? (params.role === "admin" ? 30 : 12),
    now,
  );
  return db.prepare("SELECT * FROM users WHERE id = ?").get(id) as unknown as UserRow;
}

function listUserVaultsAndAutoClaim(user: UserRow) {
  const settings = getSystemSettings();
  if (settings.autoDiscoverNewVaults && user.role === "admin") {
    // Auto-claim newly pushed unowned vaults for admin when auto-discover is enabled
    db.prepare("UPDATE vaults SET owner_user_id = ? WHERE owner_user_id = ''").run(user.id);
  }
  const rows = db
    .prepare("SELECT * FROM vaults WHERE owner_user_id = ? ORDER BY updated_at DESC")
    .all(user.id) as unknown as VaultRow[];
  return rows.map((r) => formatVaultMeta(r, user.username));
}

function canSessionAccessVault(user: UserRow, vault: VaultRow): boolean {
  if (vault.owner_user_id === user.id) return true;
  const settings = getSystemSettings();
  if (settings.autoDiscoverNewVaults && vault.owner_user_id === "" && user.role === "admin") {
    db.prepare("UPDATE vaults SET owner_user_id = ? WHERE vault_id = ?").run(user.id, vault.vault_id);
    vault.owner_user_id = user.id;
    return true;
  }
  return false;
}

function serveStatic(reqPath: string, res: http.ServerResponse): void {
  if (!fs.existsSync(STATIC_DIR)) {
    sendJson(res, 200, {
      ok: true,
      service: "zhizhang-cloud-sync",
      message: "API running. Build cloud/web to serve Web UI here.",
    });
    return;
  }

  const safePath = path.normalize(reqPath).replace(/^(\.\.[/\\])+/, "");
  let target = path.join(STATIC_DIR, safePath === "/" ? "index.html" : safePath);
  if (!target.startsWith(STATIC_DIR) || !fs.existsSync(target) || fs.statSync(target).isDirectory()) {
    target = path.join(STATIC_DIR, "index.html");
  }
  if (!fs.existsSync(target)) {
    res.writeHead(404);
    res.end("Not Found");
    return;
  }
  const ext = path.extname(target).toLowerCase();
  res.writeHead(200, { "Content-Type": MIME_TYPES[ext] || "application/octet-stream" });
  fs.createReadStream(target).pipe(res);
}

const stmtGetVault = db.prepare("SELECT * FROM vaults WHERE vault_id = ?");
const stmtInsertVault = db.prepare(`
  INSERT INTO vaults (vault_id, auth_salt, auth_hash, version, format, updated_at, client_device, entry_count, checksum_sha256, cipher_text, owner_user_id, cipher_bytes)
  VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
`);
const stmtUpdateVault = db.prepare(`
  UPDATE vaults
  SET version = ?, format = ?, updated_at = ?, client_device = ?, entry_count = ?, checksum_sha256 = ?, cipher_text = ?, cipher_bytes = ?
  WHERE vault_id = ?
`);
const stmtInsertSnapshot = db.prepare(`
  INSERT INTO vault_snapshots (vault_id, version, updated_at, client_device, entry_count, checksum_sha256, cipher_text)
  VALUES (?, ?, ?, ?, ?, ?, ?)
`);
const stmtTrimSnapshots = db.prepare(`
  DELETE FROM vault_snapshots
  WHERE vault_id = ? AND id NOT IN (
    SELECT id FROM vault_snapshots WHERE vault_id = ? ORDER BY version DESC LIMIT ?
  )
`);
const stmtListHistory = db.prepare(`
  SELECT id, vault_id, version, updated_at, client_device, entry_count, checksum_sha256
  FROM vault_snapshots WHERE vault_id = ? ORDER BY version DESC LIMIT 20
`);
const stmtGetSnapshot = db.prepare("SELECT * FROM vault_snapshots WHERE vault_id = ? AND version = ?");

export const server = http.createServer(async (req, res) => {
  try {
    if (req.method === "OPTIONS") {
      setCorsHeaders(res);
      res.writeHead(204);
      res.end();
      return;
    }

    const url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
    const pathname = url.pathname;
    const settings = getSystemSettings();
    const maxBodyBytes = settings.maxUploadMb * 1024 * 1024;

    if (pathname === "/api/v1/health" && req.method === "GET") {
      sendJson(res, 200, {
        ok: true,
        service: "zhizhang-cloud-sync",
        protocol: "cx2-e2ee",
        timestamp: new Date().toISOString(),
      });
      return;
    }

    // ── Auth & Account Lifecycle ──────────────────────────────────────────
    if (pathname === "/api/v1/auth/bootstrap" && req.method === "GET") {
      const adminRow = db.prepare("SELECT COUNT(*) as cnt FROM users WHERE role = 'admin'").get() as { cnt: number };
      sendJson(res, 200, {
        initialized: adminRow.cnt > 0,
        allowSelfRegistration: settings.allowSelfRegistration,
        autoDiscoverNewVaults: settings.autoDiscoverNewVaults,
      });
      return;
    }

    if (pathname === "/api/v1/auth/setup-admin" && req.method === "POST") {
      const adminRow = db.prepare("SELECT COUNT(*) as cnt FROM users WHERE role = 'admin'").get() as { cnt: number };
      if (adminRow.cnt > 0) {
        sendJson(res, 409, { error: "系统管理员已初始化，请直接登录" });
        return;
      }
      const body = await readJsonBody(req);
      const user = createUserRecord({
        username: String(body.username || ""),
        displayName: typeof body.displayName === "string" ? body.displayName : undefined,
        password: String(body.password || ""),
        role: "admin",
        defaultVaultId: typeof body.defaultVaultId === "string" ? body.defaultVaultId : undefined,
      });
      const sessionToken = issueSession(user.id);
      writeAudit(user.username, "setup_admin", user.username, "Initialized primary system administrator");
      sendJson(res, 201, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
      });
      return;
    }

    if (pathname === "/api/v1/auth/register" && req.method === "POST") {
      if (!settings.allowSelfRegistration) {
        sendJson(res, 403, { error: "管理员已关闭自助注册，请联系管理员开通账号" });
        return;
      }
      const body = await readJsonBody(req);
      const user = createUserRecord({
        username: String(body.username || ""),
        displayName: typeof body.displayName === "string" ? body.displayName : undefined,
        password: String(body.password || ""),
        role: "user",
        defaultVaultId: typeof body.defaultVaultId === "string" ? body.defaultVaultId : undefined,
      });
      const sessionToken = issueSession(user.id);
      writeAudit(user.username, "register", user.username, "Self-registered standard user");
      sendJson(res, 201, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
      });
      return;
    }

    if (pathname === "/api/v1/auth/login" && req.method === "POST") {
      const body = await readJsonBody(req);
      const username = String(body.username || "").trim();
      const password = String(body.password || "");
      const user = db
        .prepare("SELECT * FROM users WHERE lower(username) = lower(?)")
        .get(username) as UserRow | undefined;
      if (!user || !verifyToken(password, user.pass_salt, user.pass_hash)) {
        sendJson(res, 401, { error: "用户名或登录密码错误" });
        return;
      }
      if (user.disabled) {
        sendJson(res, 403, { error: "该账号已被管理员停用" });
        return;
      }
      const sessionToken = issueSession(user.id);
      writeAudit(user.username, "login", user.username, `Role=${user.role}`);
      sendJson(res, 200, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
      });
      return;
    }

    if (pathname === "/api/v1/auth/logout" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind === "session") {
        db.prepare("DELETE FROM sessions WHERE token_hash = ?").run(auth.tokenHash);
      }
      sendJson(res, 200, { ok: true });
      return;
    }

    if (pathname === "/api/v1/auth/me" && req.method === "GET") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "登录态已过期，请重新登录" });
        return;
      }
      sendJson(res, 200, {
        user: sanitizeUser(auth.user),
        vaults: listUserVaultsAndAutoClaim(auth.user),
        autoDiscoverNewVaults: settings.autoDiscoverNewVaults,
      });
      return;
    }

    // ── Personal User Routes (Shared by both Admin and Normal User) ───────
    if (pathname === "/api/v1/me/password" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const body = await readJsonBody(req);
      const oldPassword = String(body.oldPassword || "");
      const newPassword = String(body.newPassword || "");
      if (!verifyToken(oldPassword, auth.user.pass_salt, auth.user.pass_hash)) {
        sendJson(res, 403, { error: "原登录密码不正确" });
        return;
      }
      if (newPassword.length < 6) {
        sendJson(res, 400, { error: "新密码至少需要 6 位" });
        return;
      }
      const salt = crypto.randomBytes(16).toString("hex");
      const hash = hashSecret(newPassword, salt).toString("hex");
      db.prepare("UPDATE users SET pass_salt = ?, pass_hash = ? WHERE id = ?").run(salt, hash, auth.user.id);
      writeAudit(auth.user.username, "change_password", auth.user.username);
      sendJson(res, 200, { ok: true });
      return;
    }

    if (pathname === "/api/v1/me/vaults" && req.method === "GET") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      sendJson(res, 200, { vaults: listUserVaultsAndAutoClaim(auth.user) });
      return;
    }

    if (pathname === "/api/v1/me/vaults/bind" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const body = await readJsonBody(req);
      const vaultId = String(body.vaultId || "").trim();
      const syncToken = String(body.syncToken || "").trim();
      if (!isValidVaultId(vaultId)) {
        sendJson(res, 400, { error: "Invalid vaultId format (3-64 chars: a-zA-Z0-9._-)" });
        return;
      }
      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;
      if (!existing) {
        sendJson(res, 404, { error: "云端尚未找到该账本，请先从手机推送一次或新建账本" });
        return;
      }
      if (existing.owner_user_id && existing.owner_user_id !== auth.user.id) {
        sendJson(res, 403, { error: "该账本已绑定到其他账号" });
        return;
      }
      if (!verifyToken(syncToken, existing.auth_salt, existing.auth_hash) && !(auth.user.role === "admin" && existing.owner_user_id === "")) {
        sendJson(res, 403, { error: "访问令牌 (Sync Token) 不匹配" });
        return;
      }
      db.prepare("UPDATE vaults SET owner_user_id = ? WHERE vault_id = ?").run(auth.user.id, vaultId);
      writeAudit(auth.user.username, "bind_vault", vaultId);
      sendJson(res, 200, { ok: true, vaults: listUserVaultsAndAutoClaim(auth.user) });
      return;
    }

    const rotateTokenMatch = pathname.match(/^\/api\/v1\/me\/vaults\/([^/]+)\/sync-token$/);
    if (rotateTokenMatch && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const vaultId = decodeURIComponent(rotateTokenMatch[1]);
      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;
      if (!existing || !canSessionAccessVault(auth.user, existing)) {
        sendJson(res, 404, { error: "账本不存在或无权操作" });
        return;
      }
      const body = await readJsonBody(req);
      const customToken = typeof body.syncToken === "string" ? body.syncToken.trim() : "";
      const nextToken = customToken.length >= 6 ? customToken : `zzk_${crypto.randomBytes(12).toString("hex")}`;
      const saltHex = crypto.randomBytes(16).toString("hex");
      const hashHex = hashSecret(nextToken, saltHex).toString("hex");
      db.prepare("UPDATE vaults SET auth_salt = ?, auth_hash = ? WHERE vault_id = ?").run(saltHex, hashHex, vaultId);
      writeAudit(auth.user.username, "rotate_sync_token", vaultId, "Mobile Sync Token rotated");
      sendJson(res, 200, { ok: true, vaultId, syncToken: nextToken });
      return;
    }

    // ── Admin-Only System Management Console APIs ─────────────────────────
    if (pathname.startsWith("/api/v1/admin/")) {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      if (auth.user.role !== "admin") {
        sendJson(res, 403, { error: "仅管理员账号有权访问管理后台" });
        return;
      }

      if (pathname === "/api/v1/admin/overview" && req.method === "GET") {
        const userStats = db
          .prepare(
            `SELECT COUNT(*) as total,
                    SUM(CASE WHEN role = 'admin' THEN 1 ELSE 0 END) as admins,
                    SUM(CASE WHEN disabled = 1 THEN 1 ELSE 0 END) as disabled
             FROM users`,
          )
          .get() as { total: number; admins: number; disabled: number };
        const vaultStats = db
          .prepare(
            `SELECT COUNT(*) as totalVaults,
                    COALESCE(SUM(entry_count), 0) as totalEntries,
                    COALESCE(SUM(cipher_bytes), 0) as totalCipherBytes
             FROM vaults`,
          )
          .get() as { totalVaults: number; totalEntries: number; totalCipherBytes: number };
        const snapStats = db.prepare("SELECT COUNT(*) as totalSnapshots FROM vault_snapshots").get() as { totalSnapshots: number };
        const audits = db.prepare("SELECT id, ts, actor, action, target, detail FROM audit_logs ORDER BY id DESC LIMIT 40").all();
        sendJson(res, 200, {
          stats: {
            totalUsers: userStats.total,
            adminUsers: userStats.admins || 0,
            disabledUsers: userStats.disabled || 0,
            totalVaults: vaultStats.totalVaults,
            totalEntries: vaultStats.totalEntries,
            totalCipherBytes: vaultStats.totalCipherBytes,
            totalSnapshots: snapStats.totalSnapshots,
          },
          settings: getSystemSettings(),
          auditLogs: audits,
        });
        return;
      }

      if (pathname === "/api/v1/admin/users" && req.method === "GET") {
        const users = db.prepare("SELECT * FROM users ORDER BY created_at ASC").all() as unknown as UserRow[];
        const counts = db
          .prepare("SELECT owner_user_id, COUNT(*) as cnt FROM vaults GROUP BY owner_user_id")
          .all() as Array<{ owner_user_id: string; cnt: number }>;
        const countMap = new Map(counts.map((c) => [c.owner_user_id, c.cnt]));
        sendJson(res, 200, {
          users: users.map((u) => ({
            ...sanitizeUser(u),
            vaultCount: countMap.get(u.id) || 0,
          })),
        });
        return;
      }

      if (pathname === "/api/v1/admin/users" && req.method === "POST") {
        const body = await readJsonBody(req);
        const role: UserRole = body.role === "admin" ? "admin" : "user";
        const created = createUserRecord({
          username: String(body.username || ""),
          displayName: typeof body.displayName === "string" ? body.displayName : undefined,
          password: String(body.password || ""),
          role,
          maxVaults: typeof body.maxVaults === "number" ? body.maxVaults : undefined,
          maxSnapshots: typeof body.maxSnapshots === "number" ? body.maxSnapshots : undefined,
        });
        writeAudit(auth.user.username, "admin_create_user", created.username, `role=${created.role}`);
        sendJson(res, 201, { user: sanitizeUser(created) });
        return;
      }

      const adminUserMatch = pathname.match(/^\/api\/v1\/admin\/users\/([^/]+)$/);
      if (adminUserMatch) {
        const targetId = decodeURIComponent(adminUserMatch[1]);
        const targetUser = db.prepare("SELECT * FROM users WHERE id = ?").get(targetId) as UserRow | undefined;
        if (!targetUser) {
          sendJson(res, 404, { error: "用户不存在" });
          return;
        }

        if (req.method === "PATCH") {
          const body = await readJsonBody(req);
          const nextRole: UserRole = body.role === "admin" ? "admin" : body.role === "user" ? "user" : targetUser.role;
          const nextDisabled = typeof body.disabled === "boolean" ? (body.disabled ? 1 : 0) : targetUser.disabled;
          if (targetUser.id === auth.user.id && (nextDisabled === 1 || nextRole !== "admin")) {
            sendJson(res, 400, { error: "不能禁用或降级当前登录的管理员自身" });
            return;
          }
          const nextDisplay =
            typeof body.displayName === "string" && body.displayName.trim()
              ? body.displayName.trim().slice(0, 40)
              : targetUser.display_name;
          const nextMaxVaults =
            typeof body.maxVaults === "number" && Number.isFinite(body.maxVaults)
              ? Math.max(1, Math.min(100, Math.floor(body.maxVaults)))
              : targetUser.max_vaults;
          const nextMaxSnaps =
            typeof body.maxSnapshots === "number" && Number.isFinite(body.maxSnapshots)
              ? Math.max(1, Math.min(100, Math.floor(body.maxSnapshots)))
              : targetUser.max_snapshots;

          db.prepare(
            "UPDATE users SET display_name = ?, role = ?, disabled = ?, max_vaults = ?, max_snapshots = ? WHERE id = ?",
          ).run(nextDisplay, nextRole, nextDisabled, nextMaxVaults, nextMaxSnaps, targetId);

          if (typeof body.resetPassword === "string" && body.resetPassword.length >= 6) {
            const salt = crypto.randomBytes(16).toString("hex");
            const hash = hashSecret(body.resetPassword, salt).toString("hex");
            db.prepare("UPDATE users SET pass_salt = ?, pass_hash = ? WHERE id = ?").run(salt, hash, targetId);
            db.prepare("DELETE FROM sessions WHERE user_id = ?").run(targetId);
          }
          if (nextDisabled === 1) {
            db.prepare("DELETE FROM sessions WHERE user_id = ?").run(targetId);
          }
          const updated = db.prepare("SELECT * FROM users WHERE id = ?").get(targetId) as unknown as UserRow;
          writeAudit(
            auth.user.username,
            "admin_update_user",
            updated.username,
            `role=${updated.role},disabled=${Boolean(updated.disabled)}`,
          );
          sendJson(res, 200, { user: sanitizeUser(updated) });
          return;
        }

        if (req.method === "DELETE") {
          if (targetUser.id === auth.user.id) {
            sendJson(res, 400, { error: "不能删除当前登录的管理员账号" });
            return;
          }
          db.prepare("DELETE FROM sessions WHERE user_id = ?").run(targetId);
          db.prepare("UPDATE vaults SET owner_user_id = '' WHERE owner_user_id = ?").run(targetId);
          db.prepare("DELETE FROM users WHERE id = ?").run(targetId);
          writeAudit(auth.user.username, "admin_delete_user", targetUser.username);
          sendJson(res, 200, { ok: true });
          return;
        }
      }

      if (pathname === "/api/v1/admin/vaults" && req.method === "GET") {
        const rows = db
          .prepare(
            `SELECT v.*, COALESCE(u.username, '') as owner_username
             FROM vaults v
             LEFT JOIN users u ON u.id = v.owner_user_id
             ORDER BY v.updated_at DESC`,
          )
          .all() as unknown as Array<VaultRow & { owner_username: string }>;
        sendJson(res, 200, {
          vaults: rows.map((r) => formatVaultMeta(r, r.owner_username)),
        });
        return;
      }

      const adminAssignMatch = pathname.match(/^\/api\/v1\/admin\/vaults\/([^/]+)\/assign$/);
      if (adminAssignMatch && req.method === "POST") {
        const vaultId = decodeURIComponent(adminAssignMatch[1]);
        const body = await readJsonBody(req);
        const ownerUserId = typeof body.ownerUserId === "string" ? body.ownerUserId.trim() : "";
        const vault = stmtGetVault.get(vaultId) as VaultRow | undefined;
        if (!vault) {
          sendJson(res, 404, { error: "账本不存在" });
          return;
        }
        if (ownerUserId) {
          const targetUser = db.prepare("SELECT username FROM users WHERE id = ?").get(ownerUserId) as { username: string } | undefined;
          if (!targetUser) {
            sendJson(res, 404, { error: "目标用户不存在" });
            return;
          }
        }
        db.prepare("UPDATE vaults SET owner_user_id = ? WHERE vault_id = ?").run(ownerUserId, vaultId);
        writeAudit(auth.user.username, "admin_assign_vault", vaultId, `owner=${ownerUserId || "unassigned"}`);
        sendJson(res, 200, { ok: true });
        return;
      }

      const adminDeleteVaultMatch = pathname.match(/^\/api\/v1\/admin\/vaults\/([^/]+)$/);
      if (adminDeleteVaultMatch && req.method === "DELETE") {
        const vaultId = decodeURIComponent(adminDeleteVaultMatch[1]);
        db.prepare("DELETE FROM vault_snapshots WHERE vault_id = ?").run(vaultId);
        db.prepare("DELETE FROM vaults WHERE vault_id = ?").run(vaultId);
        writeAudit(auth.user.username, "admin_delete_vault", vaultId);
        sendJson(res, 200, { ok: true });
        return;
      }

      if (pathname === "/api/v1/admin/settings" && req.method === "PUT") {
        const body = await readJsonBody(req);
        const upsert = db.prepare("INSERT OR REPLACE INTO system_settings (key, value) VALUES (?, ?)");
        if (typeof body.allowSelfRegistration === "boolean") {
          upsert.run("allowSelfRegistration", String(body.allowSelfRegistration));
        }
        if (typeof body.autoDiscoverNewVaults === "boolean") {
          upsert.run("autoDiscoverNewVaults", String(body.autoDiscoverNewVaults));
        }
        if (typeof body.maxUploadMb === "number" && Number.isFinite(body.maxUploadMb)) {
          upsert.run("maxUploadMb", String(Math.max(1, Math.min(100, Math.floor(body.maxUploadMb)))));
        }
        const next = getSystemSettings();
        writeAudit(auth.user.username, "admin_update_settings", "system", JSON.stringify(next));
        sendJson(res, 200, { settings: next });
        return;
      }
    }

    // ── E2EE Vault History & Snapshots (Supports both Session Token & Sync Token) ──
    const historyMatch = pathname.match(/^\/api\/v1\/vaults\/([^/]+)\/history(?:\/(\d+))?$/);
    if (historyMatch) {
      const vaultId = decodeURIComponent(historyMatch[1]);
      const snapVersion = historyMatch[2] ? Number(historyMatch[2]) : null;
      if (!isValidVaultId(vaultId)) {
        sendJson(res, 400, { error: "Invalid vaultId format (3-64 chars: a-zA-Z0-9._-)" });
        return;
      }
      const auth = resolveAuth(req);
      if (auth.kind === "none" || (auth.kind === "sync_token" && auth.token.length < 4)) {
        sendJson(res, 401, { error: "Missing or too short sync access token" });
        return;
      }
      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;
      if (!existing) {
        sendJson(res, 404, { error: "Vault not found" });
        return;
      }
      const authorized =
        auth.kind === "session"
          ? canSessionAccessVault(auth.user, existing)
          : verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
      if (!authorized) {
        sendJson(res, 403, { error: "Invalid sync access token" });
        return;
      }

      if (req.method === "GET" && snapVersion !== null) {
        const snap = stmtGetSnapshot.get(vaultId, snapVersion) as
          | {
              version: number;
              updated_at: string;
              client_device: string;
              entry_count: number;
              checksum_sha256: string;
              cipher_text: string;
            }
          | undefined;
        if (!snap) {
          sendJson(res, 404, { error: "Snapshot not found" });
          return;
        }
        sendJson(res, 200, {
          vaultId,
          version: snap.version,
          format: "chaoxi.encrypted_backup.v2",
          updatedAt: snap.updated_at,
          clientDevice: snap.client_device,
          entryCount: snap.entry_count,
          checksumSha256: snap.checksum_sha256,
          cipherText: snap.cipher_text,
        });
        return;
      }

      if (req.method === "GET") {
        const rows = stmtListHistory.all(vaultId) as Array<{
          version: number;
          updated_at: string;
          client_device: string;
          entry_count: number;
          checksum_sha256: string;
        }>;
        sendJson(res, 200, {
          vaultId,
          currentVersion: existing.version,
          snapshots: rows.map((r) => ({
            version: r.version,
            updatedAt: r.updated_at,
            clientDevice: r.client_device,
            entryCount: r.entry_count,
            checksumSha256: r.checksum_sha256,
          })),
        });
        return;
      }
    }

    // ── E2EE Vault Read / Push / Delete (Zero-Knowledge Ciphertext Only) ──
    const vaultMatch = pathname.match(/^\/api\/v1\/vaults\/([^/]+)$/);
    if (vaultMatch) {
      const vaultId = decodeURIComponent(vaultMatch[1]);
      if (!isValidVaultId(vaultId)) {
        sendJson(res, 400, { error: "Invalid vaultId format (3-64 chars: a-zA-Z0-9._-)" });
        return;
      }

      const auth = resolveAuth(req);
      if (auth.kind === "none" || (auth.kind === "sync_token" && auth.token.length < 4)) {
        sendJson(res, 401, { error: "Sync access token required (min 4 chars)" });
        return;
      }

      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;

      if (req.method === "GET") {
        if (!existing) {
          sendJson(res, 404, { error: "Vault not found on cloud" });
          return;
        }
        const authorized =
          auth.kind === "session"
            ? canSessionAccessVault(auth.user, existing)
            : verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
        if (!authorized) {
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        sendJson(res, 200, formatVaultResponse(existing));
        return;
      }

      if (req.method === "PUT") {
        const body = await readJsonBody(req, maxBodyBytes);
        const cipherText = typeof body.cipherText === "string" ? body.cipherText.trim() : "";
        if (!cipherText.startsWith("cx2:") || cipherText.length < 48) {
          sendJson(res, 400, { error: "Only cx2: end-to-end encrypted cipherText is accepted" });
          return;
        }

        const format =
          typeof body.format === "string" && body.format.trim()
            ? body.format.trim()
            : "chaoxi.encrypted_backup.v2";
        const updatedAt =
          typeof body.updatedAt === "string" && body.updatedAt.trim()
            ? body.updatedAt.trim()
            : new Date().toISOString();
        const clientDevice =
          typeof body.clientDevice === "string" ? body.clientDevice.slice(0, 64) : "client";
        const entryCount =
          typeof body.entryCount === "number" && Number.isFinite(body.entryCount)
            ? Math.max(0, Math.floor(body.entryCount))
            : 0;
        const checksumSha256 = sha256Hex(cipherText);
        const cipherBytes = Buffer.byteLength(cipherText, "utf-8");
        const expectedVersion =
          typeof body.expectedVersion === "number" && Number.isFinite(body.expectedVersion)
            ? Math.floor(body.expectedVersion)
            : null;
        const forceOverwrite = body.force === true;

        if (!existing) {
          let ownerUserId = "";
          let tokenToHash = "";
          if (auth.kind === "session") {
            const ownedCount = (
              db.prepare("SELECT COUNT(*) as cnt FROM vaults WHERE owner_user_id = ?").get(auth.user.id) as { cnt: number }
            ).cnt;
            if (ownedCount >= auth.user.max_vaults) {
              sendJson(res, 403, { error: `已达到账本数量上限 (${auth.user.max_vaults})` });
              return;
            }
            ownerUserId = auth.user.id;
            tokenToHash = crypto.randomBytes(16).toString("hex");
          } else {
            tokenToHash = auth.token;
          }

          const saltHex = crypto.randomBytes(16).toString("hex");
          const hashHex = hashSecret(tokenToHash, saltHex).toString("hex");
          const initialVersion = 1;
          stmtInsertVault.run(
            vaultId,
            saltHex,
            hashHex,
            initialVersion,
            format,
            updatedAt,
            clientDevice,
            entryCount,
            checksumSha256,
            cipherText,
            ownerUserId,
            cipherBytes,
          );
          stmtInsertSnapshot.run(
            vaultId,
            initialVersion,
            updatedAt,
            clientDevice,
            entryCount,
            checksumSha256,
            cipherText,
          );
          const created = stmtGetVault.get(vaultId) as unknown as VaultRow;
          writeAudit(auth.kind === "session" ? auth.user.username : clientDevice, "create_vault", vaultId);
          sendJson(res, 201, formatVaultResponse(created));
          return;
        }

        const authorized =
          auth.kind === "session"
            ? canSessionAccessVault(auth.user, existing)
            : verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
        if (!authorized) {
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }

        if (!forceOverwrite && expectedVersion !== null && expectedVersion !== existing.version) {
          sendJson(res, 409, {
            error: "Cloud vault has a newer version",
            latest: formatVaultResponse(existing),
          });
          return;
        }

        const maxSnapshots = existing.owner_user_id
          ? (
              db.prepare("SELECT max_snapshots FROM users WHERE id = ?").get(existing.owner_user_id) as
                | { max_snapshots: number }
                | undefined
            )?.max_snapshots || 20
          : 12;

        const nextVersion = existing.version + 1;
        stmtUpdateVault.run(
          nextVersion,
          format,
          updatedAt,
          clientDevice,
          entryCount,
          checksumSha256,
          cipherText,
          cipherBytes,
          vaultId,
        );
        stmtInsertSnapshot.run(
          vaultId,
          nextVersion,
          updatedAt,
          clientDevice,
          entryCount,
          checksumSha256,
          cipherText,
        );
        stmtTrimSnapshots.run(vaultId, vaultId, maxSnapshots);

        const updated = stmtGetVault.get(vaultId) as unknown as VaultRow;
        sendJson(res, 200, formatVaultResponse(updated));
        return;
      }

      if (req.method === "DELETE") {
        if (!existing) {
          sendJson(res, 404, { error: "Vault not found" });
          return;
        }
        const authorized =
          auth.kind === "session"
            ? canSessionAccessVault(auth.user, existing)
            : verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
        if (!authorized) {
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        db.prepare("DELETE FROM vault_snapshots WHERE vault_id = ?").run(vaultId);
        db.prepare("DELETE FROM vaults WHERE vault_id = ?").run(vaultId);
        writeAudit(auth.kind === "session" ? auth.user.username : "sync_token", "delete_vault", vaultId);
        sendJson(res, 200, { ok: true, deletedVaultId: vaultId });
        return;
      }
    }

    if (pathname.startsWith("/api/")) {
      sendJson(res, 404, { error: "API route not found" });
      return;
    }

    serveStatic(pathname, res);
  } catch (err) {
    const message = err instanceof Error ? err.message : "Internal server error";
    const status = message === "Payload too large" ? 413 : message === "Invalid JSON body" ? 400 : 500;
    sendJson(res, status, { error: message });
  }
});

if (process.argv[1] && path.resolve(process.argv[1]) === path.resolve(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1"))) {
  server.listen(PORT, HOST, () => {
    console.log(`ZhiZhang E2EE Cloud Server listening on http://${HOST}:${PORT}`);
  });
}

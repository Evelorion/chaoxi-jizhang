import http from "node:http";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { promisify } from "node:util";
import { DatabaseSync } from "node:sqlite";
import {
  buildOtpAuthUri,
  generateRecoveryCodes,
  generateTotpSecret,
  toBase64Url,
  verifyTotpCode,
  verifyWebAuthnAssertion,
  verifyWebAuthnRegistration,
} from "./security.js";

const scryptAsync = promisify(crypto.scrypt);

const PORT = Number(process.env.PORT || 8787);
const HOST = process.env.HOST || "0.0.0.0";
const DATA_DIR = path.resolve(process.env.DATA_DIR || "./data");
const STATIC_DIR = path.resolve(process.env.WEB_DIST_DIR || "../web/dist");
const DEFAULT_MAX_BODY_BYTES = Number(process.env.MAX_BODY_BYTES || 20 * 1024 * 1024);
const SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const SESSION_PREFIX = "zzs_";
const ALLOWED_ORIGIN = (process.env.CORS_ORIGIN || "").trim();
const PUBLIC_ORIGIN = (process.env.PUBLIC_ORIGIN || "").trim().replace(/\/+$/, "");
const TRUST_PROXY = process.env.TRUST_PROXY === "true" || process.env.TRUST_PROXY === "1";
const TRUST_CF_HEADER = process.env.TRUST_CF_HEADER === "true" || process.env.TRUST_CF_HEADER === "1";
const MAX_UNOWNED_VAULTS = Math.max(1, Number(process.env.MAX_UNOWNED_VAULTS || 10));
const MAX_RATE_BUCKETS = 10_000;

class HttpError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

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
  CREATE TABLE IF NOT EXISTS user_totp (
    user_id TEXT PRIMARY KEY,
    secret TEXT NOT NULL,
    enabled INTEGER NOT NULL DEFAULT 0,
    recovery_hashes TEXT NOT NULL DEFAULT '[]',
    updated_at TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS user_passkeys (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    label TEXT NOT NULL,
    public_key_spki TEXT NOT NULL,
    alg INTEGER NOT NULL,
    sign_count INTEGER NOT NULL DEFAULT 0,
    transports TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    last_used_at TEXT NOT NULL DEFAULT ''
  );
  CREATE TABLE IF NOT EXISTS webauthn_challenges (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL DEFAULT '',
    challenge TEXT NOT NULL,
    kind TEXT NOT NULL,
    rp_id TEXT NOT NULL,
    origin TEXT NOT NULL,
    expires_at TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS auth_pending_2fa (
    ticket TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    expires_at TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS user_key_bundles (
    user_id TEXT PRIMARY KEY,
    wrapped_by_password TEXT NOT NULL,
    wrapped_by_recovery TEXT NOT NULL,
    recovery_auth_salt TEXT NOT NULL,
    recovery_auth_hash TEXT NOT NULL,
    key_version INTEGER NOT NULL DEFAULT 1,
    updated_at TEXT NOT NULL
  );
  CREATE TABLE IF NOT EXISTS auth_recovery_tickets (
    ticket TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    expires_at TEXT NOT NULL
  );
  CREATE INDEX IF NOT EXISTS idx_snapshots_vault ON vault_snapshots(vault_id, version DESC);
  CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);
  CREATE INDEX IF NOT EXISTS idx_passkeys_user ON user_passkeys(user_id);
`);

function ensureColumn(table: string, col: string, ddl: string): void {
  const cols = db.prepare(`PRAGMA table_info(${table})`).all() as Array<{ name: string }>;
  if (!cols.some((c) => c.name === col)) {
    db.exec(`ALTER TABLE ${table} ADD COLUMN ${ddl}`);
  }
}

ensureColumn("vaults", "owner_user_id", "owner_user_id TEXT NOT NULL DEFAULT ''");
ensureColumn("vaults", "cipher_bytes", "cipher_bytes INTEGER NOT NULL DEFAULT 0");
ensureColumn("sessions", "user_agent", "user_agent TEXT NOT NULL DEFAULT ''");
ensureColumn("sessions", "ip", "ip TEXT NOT NULL DEFAULT ''");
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

const CSP_CONNECT_SRC = (process.env.CSP_CONNECT_SRC || "'self' http://localhost:* http://127.0.0.1:*").trim();

const SECURITY_CSP = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
  "font-src 'self' https://fonts.gstatic.com data:",
  "img-src 'self' data:",
  `connect-src ${CSP_CONNECT_SRC}`,
  "object-src 'none'",
  "frame-ancestors 'none'",
  "base-uri 'self'",
].join("; ");

function applySecurityHeaders(res: http.ServerResponse, req?: http.IncomingMessage): void {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("X-Frame-Options", "DENY");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
  res.setHeader("Content-Security-Policy", SECURITY_CSP);
  const proto = req?.headers["x-forwarded-proto"];
  if ((TRUST_PROXY && proto === "https") || PUBLIC_ORIGIN.startsWith("https://")) {
    res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
  }
}

function setCorsHeaders(res: http.ServerResponse, req?: http.IncomingMessage): void {
  if (ALLOWED_ORIGIN) {
    res.setHeader("Access-Control-Allow-Origin", ALLOWED_ORIGIN);
    if (ALLOWED_ORIGIN !== "*") res.setHeader("Vary", "Origin");
  } else if (req?.headers.origin) {
    const reqOrigin = req.headers.origin.trim();
    if (PUBLIC_ORIGIN && reqOrigin === PUBLIC_ORIGIN) {
      res.setHeader("Access-Control-Allow-Origin", PUBLIC_ORIGIN);
      res.setHeader("Vary", "Origin");
    }
  }
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
}

function sendJson(res: http.ServerResponse, status: number, body: unknown, req?: http.IncomingMessage): void {
  setCorsHeaders(res, req);
  applySecurityHeaders(res, req);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
  });
  res.end(JSON.stringify(body));
}

const failureBuckets = new Map<string, { count: number; resetAt: number }>();

function pruneRateBuckets(now = Date.now()): void {
  if (failureBuckets.size < MAX_RATE_BUCKETS) return;
  for (const [k, v] of failureBuckets) {
    if (now > v.resetAt) failureBuckets.delete(k);
  }
  if (failureBuckets.size >= MAX_RATE_BUCKETS) {
    const oldestKey = failureBuckets.keys().next().value;
    if (oldestKey !== undefined) failureBuckets.delete(oldestKey);
  }
}

function getClientIp(req: http.IncomingMessage): string {
  if (TRUST_PROXY) {
    if (TRUST_CF_HEADER) {
      const cfIp = req.headers["cf-connecting-ip"];
      if (typeof cfIp === "string" && cfIp.trim()) {
        return cfIp.trim().slice(0, 64);
      }
    }
    const realIp = req.headers["x-real-ip"];
    if (typeof realIp === "string" && realIp.trim()) {
      return realIp.trim().slice(0, 64);
    }
    const fwd = req.headers["x-forwarded-for"];
    if (typeof fwd === "string" && fwd.trim()) {
      const parts = fwd.split(",").map((s) => s.trim()).filter(Boolean);
      if (parts.length > 0) {
        return parts[parts.length - 1].slice(0, 64);
      }
    }
  }
  return (req.socket.remoteAddress || "unknown").slice(0, 64);
}

function getClientUa(req: http.IncomingMessage): string {
  return String(req.headers["user-agent"] || "").slice(0, 140);
}

function checkRateBucket(key: string, maxAttempts: number): number {
  const rec = failureBuckets.get(key);
  if (!rec) return 0;
  if (Date.now() > rec.resetAt) {
    failureBuckets.delete(key);
    return 0;
  }
  return rec.count >= maxAttempts ? Math.max(1, Math.ceil((rec.resetAt - Date.now()) / 60_000)) : 0;
}

function hitRateBucket(key: string, windowMs = 15 * 60_000): number {
  const now = Date.now();
  const cur = failureBuckets.get(key);
  if (!cur || now > cur.resetAt) {
    pruneRateBuckets(now);
    failureBuckets.set(key, { count: 1, resetAt: now + windowMs });
    return 1;
  }
  cur.count += 1;
  return cur.count;
}

function clearRateBucket(key: string): void {
  failureBuckets.delete(key);
}

async function hashSecret(secret: string, saltHex: string): Promise<Buffer> {
  return (await scryptAsync(secret, Buffer.from(saltHex, "hex"), 32)) as Buffer;
}

function timingSafeEq(a: Buffer, b: Buffer): boolean {
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

async function verifyToken(token: string, saltHex: string, expectedHex: string): Promise<boolean> {
  const actual = await hashSecret(token, saltHex);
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
  const kb = db.prepare("SELECT 1 FROM user_key_bundles WHERE user_id = ?").get(u.id);
  return {
    id: u.id,
    username: u.username,
    displayName: u.display_name,
    role: u.role,
    disabled: Boolean(u.disabled),
    defaultVaultId: u.default_vault_id,
    maxVaults: u.max_vaults,
    maxSnapshots: u.max_snapshots,
    hasKeyBundle: Boolean(kb),
    createdAt: u.created_at,
    lastLoginAt: u.last_login_at,
  };
}

interface KeyBundleRow {
  user_id: string;
  wrapped_by_password: string;
  wrapped_by_recovery: string;
  recovery_auth_salt: string;
  recovery_auth_hash: string;
  key_version: number;
  updated_at: string;
}

function getKeyBundleForUser(userId: string) {
  const row = db
    .prepare("SELECT wrapped_by_password, key_version, updated_at FROM user_key_bundles WHERE user_id = ?")
    .get(userId) as { wrapped_by_password: string; key_version: number; updated_at: string } | undefined;
  if (!row) return null;
  return {
    wrappedByPassword: row.wrapped_by_password,
    keyVersion: row.key_version,
    updatedAt: row.updated_at,
  };
}

function validateKeyBundleInput(raw: unknown): {
  wrappedByPassword: string;
  wrappedByRecovery: string;
  recoveryAuthToken: string;
} {
  if (!raw || typeof raw !== "object") {
    throw new HttpError(400, "无效的密钥信封参数");
  }
  const obj = raw as Record<string, unknown>;
  const wrappedByPassword = String(obj.wrappedByPassword || "").trim();
  const wrappedByRecovery = String(obj.wrappedByRecovery || "").trim();
  const recoveryAuthToken = String(obj.recoveryAuthToken || "").trim();
  if (!wrappedByPassword.startsWith("cx2:") || !wrappedByRecovery.startsWith("cx2:")) {
    throw new HttpError(400, "主密钥信封格式必须为 cx2 密文");
  }
  if (recoveryAuthToken.length < 32) {
    throw new HttpError(400, "恢复私钥认证摘要长度不足");
  }
  return { wrappedByPassword, wrappedByRecovery, recoveryAuthToken };
}

async function saveUserKeyBundle(userId: string, raw: unknown): Promise<void> {
  const { wrappedByPassword, wrappedByRecovery, recoveryAuthToken } = validateKeyBundleInput(raw);
  const existing = db.prepare("SELECT key_version FROM user_key_bundles WHERE user_id = ?").get(userId) as
    | { key_version: number }
    | undefined;
  const nextVersion = existing ? existing.key_version + 1 : 1;
  const recoveryAuthSalt = crypto.randomBytes(16).toString("hex");
  const recoveryAuthHash = (await hashSecret(recoveryAuthToken, recoveryAuthSalt)).toString("hex");
  const now = new Date().toISOString();
  db.prepare(
    `INSERT INTO user_key_bundles (user_id, wrapped_by_password, wrapped_by_recovery, recovery_auth_salt, recovery_auth_hash, key_version, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?)
     ON CONFLICT(user_id) DO UPDATE SET
       wrapped_by_password = excluded.wrapped_by_password,
       wrapped_by_recovery = excluded.wrapped_by_recovery,
       recovery_auth_salt = excluded.recovery_auth_salt,
       recovery_auth_hash = excluded.recovery_auth_hash,
       key_version = excluded.key_version,
       updated_at = excluded.updated_at`,
  ).run(userId, wrappedByPassword, wrappedByRecovery, recoveryAuthSalt, recoveryAuthHash, nextVersion, now);
}

interface PasskeyRow {
  id: string;
  user_id: string;
  label: string;
  public_key_spki: string;
  alg: number;
  sign_count: number;
  transports: string;
  created_at: string;
  last_used_at: string;
}

interface TotpRow {
  user_id: string;
  secret: string;
  enabled: number;
  recovery_hashes: string;
  updated_at: string;
}

function resolveRpContext(req: http.IncomingMessage): { origin: string; rpId: string } {
  const defaultScheme = TRUST_PROXY && req.headers["x-forwarded-proto"] === "https" ? "https" : "http";
  const rawOrigin = typeof req.headers.origin === "string" && req.headers.origin.trim()
    ? req.headers.origin.trim()
    : PUBLIC_ORIGIN || `${defaultScheme}://${req.headers.host || "localhost"}`;
  let parsed: URL;
  try {
    parsed = new URL(rawOrigin);
  } catch {
    throw new HttpError(400, "无效的 Origin 请求头");
  }
  if (PUBLIC_ORIGIN && parsed.origin !== PUBLIC_ORIGIN) {
    throw new HttpError(403, "Origin 与服务端配置的受信域名不匹配");
  }
  if (parsed.hostname === "127.0.0.1") {
    throw new HttpError(400, "浏览器 WebAuthn Passkey 要求域名访问，请改用 http://localhost:8787 或 https:// 域名");
  }
  return { origin: parsed.origin, rpId: parsed.hostname };
}

function createChallenge(userId: string, kind: "register" | "authenticate", rpId: string, origin: string) {
  db.prepare("DELETE FROM webauthn_challenges WHERE expires_at < ?").run(new Date().toISOString());
  const id = crypto.randomBytes(16).toString("hex");
  const challenge = toBase64Url(crypto.randomBytes(32));
  const expiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();
  db.prepare(
    "INSERT INTO webauthn_challenges (id, user_id, challenge, kind, rp_id, origin, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
  ).run(id, userId, challenge, kind, rpId, origin, expiresAt);
  return { id, challenge };
}

function consumeChallenge(id: string, expectedKind: "register" | "authenticate") {
  const row = db.prepare("SELECT * FROM webauthn_challenges WHERE id = ? AND kind = ?").get(id, expectedKind) as
    | { id: string; user_id: string; challenge: string; kind: string; rp_id: string; origin: string; expires_at: string }
    | undefined;
  db.prepare("DELETE FROM webauthn_challenges WHERE id = ?").run(id);
  if (!row || Date.parse(row.expires_at) < Date.now()) {
    throw new HttpError(400, "Passkey 验证挑战已过期，请重试");
  }
  return row;
}

function getSecuritySummary(userId: string) {
  const totp = db.prepare("SELECT enabled, recovery_hashes FROM user_totp WHERE user_id = ?").get(userId) as
    | { enabled: number; recovery_hashes: string }
    | undefined;
  const passkeys = db
    .prepare("SELECT id, label, alg, created_at, last_used_at FROM user_passkeys WHERE user_id = ? ORDER BY created_at DESC")
    .all(userId) as Array<{ id: string; label: string; alg: number; created_at: string; last_used_at: string }>;
  const recoveryCount = totp?.enabled ? (JSON.parse(totp.recovery_hashes || "[]") as string[]).length : 0;
  return {
    totpEnabled: Boolean(totp?.enabled),
    recoveryRemaining: recoveryCount,
    passkeys: passkeys.map((p) => ({
      id: p.id,
      label: p.label,
      alg: p.alg,
      createdAt: p.created_at,
      lastUsedAt: p.last_used_at,
    })),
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

function issueSession(userId: string, req?: http.IncomingMessage): string {
  const token = SESSION_PREFIX + crypto.randomBytes(24).toString("hex");
  const now = new Date();
  const expiresAt = new Date(now.getTime() + SESSION_TTL_MS).toISOString();
  const ua = req ? getClientUa(req) : "";
  const ip = req ? getClientIp(req) : "";
  db.prepare(
    "INSERT INTO sessions (token_hash, user_id, expires_at, created_at, user_agent, ip) VALUES (?, ?, ?, ?, ?, ?)",
  ).run(sha256Hex(token), userId, expiresAt, now.toISOString(), ua, ip);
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

async function createUserRecord(params: {
  username: string;
  displayName?: string;
  password: string;
  role: UserRole;
  defaultVaultId?: string;
  maxVaults?: number;
  maxSnapshots?: number;
}): Promise<UserRow> {
  const username = params.username.trim();
  if (!isValidUsername(username)) {
    throw new HttpError(400, "用户名需为 3-32 位字母、数字或 . _ -");
  }
  if (params.password.length < 6) {
    throw new HttpError(400, "登录密码至少需要 6 位");
  }
  const existing = db.prepare("SELECT id FROM users WHERE lower(username) = lower(?)").get(username);
  if (existing) {
    throw new HttpError(409, "用户名已被占用");
  }
  const id = crypto.randomUUID();
  const salt = crypto.randomBytes(16).toString("hex");
  const hash = (await hashSecret(params.password, salt)).toString("hex");
  let baseVault = (params.defaultVaultId || username.toLowerCase()).replace(/[^a-zA-Z0-9._-]/g, "-").slice(0, 64);
  if (baseVault.length < 3) baseVault = `u-${id.slice(0, 8)}`;
  const takenVault = db.prepare("SELECT owner_user_id FROM vaults WHERE lower(vault_id) = lower(?)").get(baseVault) as
    | { owner_user_id: string }
    | undefined;
  const defaultVaultId =
    takenVault && takenVault.owner_user_id && takenVault.owner_user_id !== id
      ? `u-${username.toLowerCase()}`.slice(0, 64)
      : baseVault;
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
    const ownedCount = (
      db.prepare("SELECT COUNT(*) as cnt FROM vaults WHERE owner_user_id = ?").get(user.id) as { cnt: number }
    ).cnt;
    const hasDefault = Boolean(
      db.prepare("SELECT 1 FROM vaults WHERE vault_id = ?").get(user.default_vault_id),
    );
    const reserveDefault = hasDefault ? 0 : 1;
    const claimBudget = Math.max(0, user.max_vaults - ownedCount - reserveDefault);
    if (claimBudget > 0) {
      db.prepare(
        `UPDATE vaults SET owner_user_id = ?
         WHERE vault_id IN (SELECT vault_id FROM vaults WHERE owner_user_id = '' ORDER BY updated_at DESC LIMIT ?)`,
      ).run(user.id, claimBudget);
    }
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

function isInsideDir(baseDir: string, candidatePath: string): boolean {
  const rel = path.relative(baseDir, candidatePath);
  return rel !== "" && !rel.startsWith("..") && !path.isAbsolute(rel);
}

function serveStatic(reqPath: string, res: http.ServerResponse, req?: http.IncomingMessage): void {
  if (!fs.existsSync(STATIC_DIR)) {
    sendJson(res, 200, {
      ok: true,
      service: "zhizhang-cloud-sync",
      message: "API running. Build cloud/web to serve Web UI here.",
    }, req);
    return;
  }

  const safePath = path.normalize(reqPath).replace(/^(\.\.[/\\])+/, "");
  let target = path.join(STATIC_DIR, safePath === "/" ? "index.html" : safePath);
  if (!isInsideDir(STATIC_DIR, target) || !fs.existsSync(target) || fs.statSync(target).isDirectory()) {
    target = path.join(STATIC_DIR, "index.html");
  }
  if (!fs.existsSync(target)) {
    applySecurityHeaders(res, req);
    res.writeHead(404);
    res.end("Not Found");
    return;
  }
  const ext = path.extname(target).toLowerCase();
  applySecurityHeaders(res, req);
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
  applySecurityHeaders(res, req);
  try {
    if (req.method === "OPTIONS") {
      setCorsHeaders(res, req);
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
      if (body.keyBundle !== undefined) validateKeyBundleInput(body.keyBundle);
      const user = await createUserRecord({
        username: String(body.username || ""),
        displayName: typeof body.displayName === "string" ? body.displayName : undefined,
        password: String(body.password || ""),
        role: "admin",
        defaultVaultId: typeof body.defaultVaultId === "string" ? body.defaultVaultId : undefined,
      });
      if (body.keyBundle !== undefined) await saveUserKeyBundle(user.id, body.keyBundle);
      const sessionToken = issueSession(user.id, req);
      writeAudit(user.username, "setup_admin", user.username, "Initialized primary system administrator");
      sendJson(res, 201, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
        keyBundle: getKeyBundleForUser(user.id),
      });
      return;
    }

    if (pathname === "/api/v1/auth/register" && req.method === "POST") {
      if (!settings.allowSelfRegistration) {
        sendJson(res, 403, { error: "管理员已关闭自助注册，请联系管理员开通账号" });
        return;
      }
      const ipKey = `reg_ip:${getClientIp(req)}`;
      if (checkRateBucket(ipKey, 15) > 0) {
        sendJson(res, 429, { error: "注册操作过于频繁，请稍后再试" });
        return;
      }
      hitRateBucket(ipKey, 15 * 60_000);
      const body = await readJsonBody(req);
      if (body.keyBundle !== undefined) validateKeyBundleInput(body.keyBundle);
      const user = await createUserRecord({
        username: String(body.username || ""),
        displayName: typeof body.displayName === "string" ? body.displayName : undefined,
        password: String(body.password || ""),
        role: "user",
        defaultVaultId: typeof body.defaultVaultId === "string" ? body.defaultVaultId : undefined,
      });
      if (body.keyBundle !== undefined) await saveUserKeyBundle(user.id, body.keyBundle);
      const sessionToken = issueSession(user.id, req);
      writeAudit(user.username, "register", user.username, "Self-registered standard user");
      sendJson(res, 201, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
        keyBundle: getKeyBundleForUser(user.id),
      });
      return;
    }

    if (pathname === "/api/v1/auth/login" && req.method === "POST") {
      const ipKey = `auth_ip:${getClientIp(req)}`;
      const ipWait = checkRateBucket(ipKey, 30);
      if (ipWait > 0) {
        sendJson(res, 429, { error: `请求过于频繁，请 ${ipWait} 分钟后再试` });
        return;
      }
      const body = await readJsonBody(req);
      const username = String(body.username || "").trim();
      const password = String(body.password || "");
      const userKey = `login_user:${username.toLowerCase()}`;
      const userWait = checkRateBucket(userKey, 5);
      if (userWait > 0) {
        sendJson(res, 429, { error: `连续失败次数过多，该账号保护性锁定 ${userWait} 分钟` });
        return;
      }
      const user = db
        .prepare("SELECT * FROM users WHERE lower(username) = lower(?)")
        .get(username) as UserRow | undefined;
      if (!user || !(await verifyToken(password, user.pass_salt, user.pass_hash))) {
        hitRateBucket(ipKey, 15 * 60_000);
        const failCount = hitRateBucket(userKey, 15 * 60_000);
        if (failCount >= 5) {
          writeAudit(username || "unknown", "account_lockout_cooldown", username, "5 failed password attempts");
        }
        sendJson(res, 401, { error: "用户名或登录密码错误" });
        return;
      }
      if (user.disabled) {
        sendJson(res, 403, { error: "该账号已被管理员停用" });
        return;
      }
      clearRateBucket(userKey);
      const totp = db.prepare("SELECT enabled FROM user_totp WHERE user_id = ?").get(user.id) as { enabled: number } | undefined;
      if (totp?.enabled) {
        db.prepare("DELETE FROM auth_pending_2fa WHERE expires_at < ?").run(new Date().toISOString());
        const ticket = "zz2fa_" + crypto.randomBytes(20).toString("hex");
        const expiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();
        db.prepare("INSERT INTO auth_pending_2fa (ticket, user_id, expires_at) VALUES (?, ?, ?)").run(
          ticket,
          user.id,
          expiresAt,
        );
        sendJson(res, 200, {
          requires2fa: true,
          pendingTicket: ticket,
          user: sanitizeUser(user),
        });
        return;
      }
      const sessionToken = issueSession(user.id, req);
      writeAudit(user.username, "login", user.username, `Role=${user.role}`);
      sendJson(res, 200, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
        keyBundle: getKeyBundleForUser(user.id),
      });
      return;
    }

    if (pathname === "/api/v1/auth/login/2fa" && req.method === "POST") {
      const body = await readJsonBody(req);
      const pendingTicket = String(body.pendingTicket || "").trim();
      const code = String(body.code || "").trim();
      const tfaKey = `tfa_ticket:${pendingTicket}`;
      if (checkRateBucket(tfaKey, 5) > 0) {
        db.prepare("DELETE FROM auth_pending_2fa WHERE ticket = ?").run(pendingTicket);
        sendJson(res, 429, { error: "动态验证码连续错误过多，请重新输入账号密码" });
        return;
      }
      const pending = db.prepare("SELECT * FROM auth_pending_2fa WHERE ticket = ?").get(pendingTicket) as
        | { ticket: string; user_id: string; expires_at: string }
        | undefined;
      if (!pending || Date.parse(pending.expires_at) < Date.now()) {
        if (pending) db.prepare("DELETE FROM auth_pending_2fa WHERE ticket = ?").run(pendingTicket);
        sendJson(res, 401, { error: "2FA 登录验证会话已过期，请重新输入密码" });
        return;
      }
      const user = db.prepare("SELECT * FROM users WHERE id = ?").get(pending.user_id) as UserRow | undefined;
      const totp = db.prepare("SELECT * FROM user_totp WHERE user_id = ? AND enabled = 1").get(pending.user_id) as TotpRow | undefined;
      if (!user || user.disabled || !totp) {
        sendJson(res, 403, { error: "账号或 2FA 状态异常" });
        return;
      }

      let verified = verifyTotpCode(totp.secret, code);
      let usedRecovery = false;
      if (!verified) {
        const cleanCode = code.toUpperCase().replace(/\s+/g, "");
        const candidateHash = sha256Hex(cleanCode);
        const hashes = JSON.parse(totp.recovery_hashes || "[]") as string[];
        const idx = hashes.indexOf(candidateHash);
        if (idx >= 0) {
          verified = true;
          usedRecovery = true;
          hashes.splice(idx, 1);
          db.prepare("UPDATE user_totp SET recovery_hashes = ?, updated_at = ? WHERE user_id = ?").run(
            JSON.stringify(hashes),
            new Date().toISOString(),
            user.id,
          );
        }
      }

      if (!verified) {
        hitRateBucket(tfaKey, 5 * 60_000);
        sendJson(res, 401, { error: "动态验证码或备用恢复码不正确" });
        return;
      }
      clearRateBucket(tfaKey);
      db.prepare("DELETE FROM auth_pending_2fa WHERE ticket = ?").run(pendingTicket);
      const sessionToken = issueSession(user.id, req);
      writeAudit(user.username, "login_2fa", user.username, usedRecovery ? "recovery_code" : "totp");
      sendJson(res, 200, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
        keyBundle: getKeyBundleForUser(user.id),
      });
      return;
    }

    if (pathname === "/api/v1/auth/passkey/options" && req.method === "POST") {
      const pkIpKey = `pk_opt_ip:${getClientIp(req)}`;
      if (checkRateBucket(pkIpKey, 30) > 0) {
        sendJson(res, 429, { error: "Passkey 请求过于频繁，请稍后再试" });
        return;
      }
      hitRateBucket(pkIpKey, 15 * 60_000);
      const body = await readJsonBody(req);
      const username = typeof body.username === "string" ? body.username.trim() : "";
      const { origin, rpId } = resolveRpContext(req);
      let allowCredentials: Array<{ type: "public-key"; id: string; transports?: string[] }> = [];
      let scopedUserId = "";
      if (username) {
        const u = db.prepare("SELECT id, disabled FROM users WHERE lower(username) = lower(?)").get(username) as
          | { id: string; disabled: number }
          | undefined;
        if (!u || u.disabled) {
          sendJson(res, 404, { error: "账号不存在或已停用" });
          return;
        }
        const keys = db.prepare("SELECT id, transports FROM user_passkeys WHERE user_id = ?").all(u.id) as Array<{
          id: string;
          transports: string;
        }>;
        if (keys.length === 0) {
          sendJson(res, 400, { error: "该账号尚未绑定任何 Passkey，请先用密码登录后在「云端与安全」绑定" });
          return;
        }
        scopedUserId = u.id;
        allowCredentials = keys.map((k) => ({
          type: "public-key",
          id: k.id,
          transports: JSON.parse(k.transports || "[]") as string[],
        }));
      }
      const ch = createChallenge(scopedUserId, "authenticate", rpId, origin);
      sendJson(res, 200, {
        challengeId: ch.id,
        options: {
          challenge: ch.challenge,
          rpId,
          allowCredentials,
          userVerification: "preferred",
          timeout: 60000,
        },
      });
      return;
    }

    if (pathname === "/api/v1/auth/passkey/verify" && req.method === "POST") {
      const pkVerKey = `pk_ver_ip:${getClientIp(req)}`;
      if (checkRateBucket(pkVerKey, 20) > 0) {
        sendJson(res, 429, { error: "Passkey 验证失败过多，请稍后再试" });
        return;
      }
      const body = await readJsonBody(req);
      const challengeId = String(body.challengeId || "");
      const credential = (body.credential || {}) as {
        id?: string;
        response?: { clientDataJSON?: string; authenticatorData?: string; signature?: string };
      };
      const ch = consumeChallenge(challengeId, "authenticate");
      const credId = String(credential.id || "");
      const pk = db.prepare("SELECT * FROM user_passkeys WHERE id = ?").get(credId) as PasskeyRow | undefined;
      if (!pk) {
        hitRateBucket(pkVerKey, 15 * 60_000);
        sendJson(res, 404, { error: "未在服务器找到此 Passkey 凭证" });
        return;
      }
      if (ch.user_id && pk.user_id !== ch.user_id) {
        hitRateBucket(pkVerKey, 15 * 60_000);
        sendJson(res, 403, { error: "Passkey 与所选用户不匹配" });
        return;
      }
      const user = db.prepare("SELECT * FROM users WHERE id = ?").get(pk.user_id) as UserRow | undefined;
      if (!user || user.disabled) {
        hitRateBucket(pkVerKey, 15 * 60_000);
        sendJson(res, 403, { error: "关联账号已停用或不存在" });
        return;
      }
      let newSignCount = 0;
      try {
        ({ newSignCount } = verifyWebAuthnAssertion({
          clientDataJSON: String(credential.response?.clientDataJSON || ""),
          authenticatorData: String(credential.response?.authenticatorData || ""),
          signature: String(credential.response?.signature || ""),
          expectedChallenge: ch.challenge,
          expectedOrigin: ch.origin,
          expectedRpId: ch.rp_id,
          storedPublicKeyPem: pk.public_key_spki,
          storedSignCount: pk.sign_count,
        }));
      } catch (e) {
        hitRateBucket(pkVerKey, 15 * 60_000);
        throw new HttpError(401, e instanceof Error ? e.message : "Passkey 签名校验失败");
      }
      clearRateBucket(pkVerKey);
      db.prepare("UPDATE user_passkeys SET sign_count = ?, last_used_at = ? WHERE id = ?").run(
        newSignCount,
        new Date().toISOString(),
        pk.id,
      );
      const sessionToken = issueSession(user.id, req);
      writeAudit(user.username, "login_passkey", user.username, `key=${pk.label}`);
      sendJson(res, 200, {
        sessionToken,
        user: sanitizeUser(user),
        vaults: listUserVaultsAndAutoClaim(user),
        keyBundle: getKeyBundleForUser(user.id),
      });
      return;
    }

    if (pathname === "/api/v1/auth/recovery/fetch" && req.method === "POST") {
      const ipKey = `rec_ip:${getClientIp(req)}`;
      const ipWait = checkRateBucket(ipKey, 20);
      if (ipWait > 0) {
        sendJson(res, 429, { error: `私钥恢复请求过于频繁，请 ${ipWait} 分钟后再试` });
        return;
      }
      const body = await readJsonBody(req);
      const username = String(body.username || "").trim();
      const recoveryAuthToken = String(body.recoveryAuthToken || "").trim();
      const userKey = `rec_user:${username.toLowerCase()}`;
      const userWait = checkRateBucket(userKey, 5);
      if (userWait > 0) {
        sendJson(res, 429, { error: `连续私钥验证失败过多，该账号保护性锁定 ${userWait} 分钟` });
        return;
      }
      const user = db
        .prepare("SELECT * FROM users WHERE lower(username) = lower(?)")
        .get(username) as UserRow | undefined;
      const bundle = user
        ? (db.prepare("SELECT * FROM user_key_bundles WHERE user_id = ?").get(user.id) as KeyBundleRow | undefined)
        : undefined;
      if (
        !user ||
        user.disabled ||
        !bundle ||
        !recoveryAuthToken ||
        !(await verifyToken(recoveryAuthToken, bundle.recovery_auth_salt, bundle.recovery_auth_hash))
      ) {
        hitRateBucket(ipKey, 15 * 60_000);
        hitRateBucket(userKey, 15 * 60_000);
        sendJson(res, 401, { error: "用户名或恢复私钥不正确（若尚未启用私钥信封，请联系管理员）" });
        return;
      }
      clearRateBucket(userKey);
      db.prepare("DELETE FROM auth_recovery_tickets WHERE expires_at < ?").run(new Date().toISOString());
      const ticket = "zzrec_" + crypto.randomBytes(20).toString("hex");
      const expiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();
      db.prepare("INSERT INTO auth_recovery_tickets (ticket, user_id, expires_at) VALUES (?, ?, ?)").run(
        ticket,
        user.id,
        expiresAt,
      );
      sendJson(res, 200, {
        recoveryTicket: ticket,
        wrappedByRecovery: bundle.wrapped_by_recovery,
        keyVersion: bundle.key_version,
      });
      return;
    }

    if (pathname === "/api/v1/auth/recovery/complete" && req.method === "POST") {
      const body = await readJsonBody(req);
      const recoveryTicket = String(body.recoveryTicket || "").trim();
      const newPassword = String(body.newPassword || "");
      const wrappedByPassword = String(body.wrappedByPassword || "").trim();
      if (newPassword.length < 6) {
        sendJson(res, 400, { error: "新登录密码至少需要 6 位" });
        return;
      }
      if (!wrappedByPassword.startsWith("cx2:")) {
        sendJson(res, 400, { error: "重封后的主密钥信封格式无效" });
        return;
      }
      const row = db.prepare("SELECT * FROM auth_recovery_tickets WHERE ticket = ?").get(recoveryTicket) as
        | { ticket: string; user_id: string; expires_at: string }
        | undefined;
      if (row) db.prepare("DELETE FROM auth_recovery_tickets WHERE ticket = ?").run(recoveryTicket);
      if (!row || Date.parse(row.expires_at) < Date.now()) {
        sendJson(res, 401, { error: "恢复凭据已过期，请重新验证恢复私钥" });
        return;
      }
      const user = db.prepare("SELECT * FROM users WHERE id = ?").get(row.user_id) as UserRow | undefined;
      if (!user || user.disabled) {
        sendJson(res, 403, { error: "关联账号不存在或已停用" });
        return;
      }
      const salt = crypto.randomBytes(16).toString("hex");
      const hash = (await hashSecret(newPassword, salt)).toString("hex");
      const now = new Date().toISOString();
      db.prepare("UPDATE users SET pass_salt = ?, pass_hash = ? WHERE id = ?").run(salt, hash, user.id);
      db.prepare("UPDATE user_key_bundles SET wrapped_by_password = ?, updated_at = ? WHERE user_id = ?").run(
        wrappedByPassword,
        now,
        user.id,
      );
      db.prepare("DELETE FROM sessions WHERE user_id = ?").run(user.id);
      clearRateBucket(`login_user:${user.username.toLowerCase()}`);
      clearRateBucket(`rec_user:${user.username.toLowerCase()}`);
      writeAudit(user.username, "recovery_reset_password", user.username, "Recovered via private recovery key");
      sendJson(res, 200, { ok: true, username: user.username });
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
        keyBundle: getKeyBundleForUser(auth.user.id),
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
      const pwdRateKey = `chg_pwd:${auth.user.id}`;
      if (checkRateBucket(pwdRateKey, 8) > 0) {
        sendJson(res, 429, { error: "密码校验连续失败过多，请稍后再试" });
        return;
      }
      const body = await readJsonBody(req);
      const oldPassword = String(body.oldPassword || "");
      const newPassword = String(body.newPassword || "");
      const wrappedByPassword = typeof body.wrappedByPassword === "string" ? body.wrappedByPassword.trim() : "";
      if (!(await verifyToken(oldPassword, auth.user.pass_salt, auth.user.pass_hash))) {
        hitRateBucket(pwdRateKey, 15 * 60_000);
        sendJson(res, 403, { error: "原登录密码不正确" });
        return;
      }
      clearRateBucket(pwdRateKey);
      if (newPassword.length < 6) {
        sendJson(res, 400, { error: "新密码至少需要 6 位" });
        return;
      }
      const existingBundle = getKeyBundleForUser(auth.user.id);
      if (existingBundle && !wrappedByPassword.startsWith("cx2:")) {
        sendJson(res, 400, { error: "修改登录密码需同时提供新密码重封后的主密钥信封" });
        return;
      }
      const salt = crypto.randomBytes(16).toString("hex");
      const hash = (await hashSecret(newPassword, salt)).toString("hex");
      db.prepare("UPDATE users SET pass_salt = ?, pass_hash = ? WHERE id = ?").run(salt, hash, auth.user.id);
      if (existingBundle && wrappedByPassword) {
        db.prepare("UPDATE user_key_bundles SET wrapped_by_password = ?, updated_at = ? WHERE user_id = ?").run(
          wrappedByPassword,
          new Date().toISOString(),
          auth.user.id,
        );
      }
      // Revoke all other active device sessions on password change
      db.prepare("DELETE FROM sessions WHERE user_id = ? AND token_hash != ?").run(auth.user.id, auth.tokenHash);
      writeAudit(auth.user.username, "change_password", auth.user.username, "Revoked other active sessions");
      sendJson(res, 200, { ok: true });
      return;
    }

    if (pathname === "/api/v1/me/key-bundle" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const body = await readJsonBody(req);
      const existing = getKeyBundleForUser(auth.user.id);
      if (existing) {
        const kbRateKey = `kb_rot:${auth.user.id}`;
        if (checkRateBucket(kbRateKey, 8) > 0) {
          sendJson(res, 429, { error: "密码校验连续失败过多，请稍后再试" });
          return;
        }
        const currentPassword = String(body.currentPassword || "");
        if (!(await verifyToken(currentPassword, auth.user.pass_salt, auth.user.pass_hash))) {
          hitRateBucket(kbRateKey, 15 * 60_000);
          sendJson(res, 403, { error: "轮换恢复私钥需校验当前登录密码" });
          return;
        }
        clearRateBucket(kbRateKey);
      }
      await saveUserKeyBundle(auth.user.id, body.keyBundle);
      writeAudit(auth.user.username, "update_key_bundle", auth.user.username, existing ? "Rotated recovery key" : "Upgraded to key bundle");
      sendJson(res, 200, {
        ok: true,
        user: sanitizeUser(auth.user),
        keyBundle: getKeyBundleForUser(auth.user.id),
      });
      return;
    }

    // ── Active Sessions Inspection & Revocation ──────────────────────────
    if (pathname === "/api/v1/me/sessions" && req.method === "GET") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      db.prepare("DELETE FROM sessions WHERE expires_at < ?").run(new Date().toISOString());
      const rows = db
        .prepare("SELECT token_hash, created_at, expires_at, user_agent, ip FROM sessions WHERE user_id = ? ORDER BY created_at DESC")
        .all(auth.user.id) as Array<{
        token_hash: string;
        created_at: string;
        expires_at: string;
        user_agent: string;
        ip: string;
      }>;
      sendJson(res, 200, {
        sessions: rows.map((r) => ({
          id: r.token_hash.slice(0, 12),
          userAgent: r.user_agent,
          ip: r.ip,
          createdAt: r.created_at,
          expiresAt: r.expires_at,
          isCurrent: r.token_hash === auth.tokenHash,
        })),
      });
      return;
    }

    if (pathname === "/api/v1/me/sessions/revoke-others" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      db.prepare("DELETE FROM sessions WHERE user_id = ? AND token_hash != ?").run(auth.user.id, auth.tokenHash);
      writeAudit(auth.user.username, "revoke_other_sessions", auth.user.username);
      sendJson(res, 200, { ok: true });
      return;
    }

    const delSessionMatch = pathname.match(/^\/api\/v1\/me\/sessions\/([a-f0-9]{12})$/);
    if (delSessionMatch && req.method === "DELETE") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const prefix = delSessionMatch[1];
      db.prepare("DELETE FROM sessions WHERE user_id = ? AND substr(token_hash, 1, 12) = ? AND token_hash != ?").run(
        auth.user.id,
        prefix,
        auth.tokenHash,
      );
      writeAudit(auth.user.username, "revoke_session", prefix);
      sendJson(res, 200, { ok: true });
      return;
    }

    // ── Personal Security: Passkey (WebAuthn) & 2FA (TOTP) ────────────────
    if (pathname === "/api/v1/me/security" && req.method === "GET") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      sendJson(res, 200, getSecuritySummary(auth.user.id));
      return;
    }

    if (pathname === "/api/v1/me/2fa/setup" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const existingTotp = db.prepare("SELECT enabled FROM user_totp WHERE user_id = ?").get(auth.user.id) as
        | { enabled: number }
        | undefined;
      if (existingTotp?.enabled) {
        sendJson(res, 409, { error: "当前账号已启用 2FA，请先验证密码或动态口令关闭后再重新配置" });
        return;
      }
      const secret = generateTotpSecret();
      const now = new Date().toISOString();
      db.prepare(
        `INSERT INTO user_totp (user_id, secret, enabled, recovery_hashes, updated_at)
         VALUES (?, ?, 0, '[]', ?)
         ON CONFLICT(user_id) DO UPDATE SET secret = excluded.secret, enabled = 0, recovery_hashes = '[]', updated_at = excluded.updated_at`,
      ).run(auth.user.id, secret, now);
      const otpauthUri = buildOtpAuthUri(auth.user.username, secret);
      sendJson(res, 200, { secret, otpauthUri });
      return;
    }

    if (pathname === "/api/v1/me/2fa/enable" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const body = await readJsonBody(req);
      const code = String(body.code || "").trim();
      const row = db.prepare("SELECT * FROM user_totp WHERE user_id = ?").get(auth.user.id) as TotpRow | undefined;
      if (!row) {
        sendJson(res, 400, { error: "请先生成 2FA 密钥" });
        return;
      }
      if (!verifyTotpCode(row.secret, code)) {
        sendJson(res, 400, { error: "6 位动态验证码不正确，请确认验证器时间与输入" });
        return;
      }
      const recoveryCodes = generateRecoveryCodes(8);
      const recoveryHashes = recoveryCodes.map((c) => sha256Hex(c));
      db.prepare("UPDATE user_totp SET enabled = 1, recovery_hashes = ?, updated_at = ? WHERE user_id = ?").run(
        JSON.stringify(recoveryHashes),
        new Date().toISOString(),
        auth.user.id,
      );
      writeAudit(auth.user.username, "enable_2fa", auth.user.username);
      sendJson(res, 200, { ok: true, recoveryCodes });
      return;
    }

    if (pathname === "/api/v1/me/2fa/disable" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const body = await readJsonBody(req);
      const password = typeof body.password === "string" ? body.password : "";
      const code = typeof body.code === "string" ? body.code.trim() : "";
      const row = db.prepare("SELECT * FROM user_totp WHERE user_id = ?").get(auth.user.id) as TotpRow | undefined;
      const disRateKey = `dis_2fa:${auth.user.id}`;
      if (checkRateBucket(disRateKey, 8) > 0) {
        sendJson(res, 429, { error: "关闭 2FA 验证连续失败过多，请稍后再试" });
        return;
      }
      const pwdOk = password.length > 0 && (await verifyToken(password, auth.user.pass_salt, auth.user.pass_hash));
      const codeOk = Boolean(row && code.length > 0 && verifyTotpCode(row.secret, code));
      if (!pwdOk && !codeOk) {
        hitRateBucket(disRateKey, 15 * 60_000);
        sendJson(res, 403, { error: "关闭 2FA 需输入登录密码或当前 6 位动态验证码" });
        return;
      }
      clearRateBucket(disRateKey);
      db.prepare("DELETE FROM user_totp WHERE user_id = ?").run(auth.user.id);
      writeAudit(auth.user.username, "disable_2fa", auth.user.username);
      sendJson(res, 200, { ok: true });
      return;
    }

    if (pathname === "/api/v1/me/passkeys/register/options" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const { origin, rpId } = resolveRpContext(req);
      const existingKeys = db
        .prepare("SELECT id, transports FROM user_passkeys WHERE user_id = ?")
        .all(auth.user.id) as Array<{ id: string; transports: string }>;
      const ch = createChallenge(auth.user.id, "register", rpId, origin);
      sendJson(res, 200, {
        challengeId: ch.id,
        options: {
          challenge: ch.challenge,
          rp: { id: rpId, name: "知账 ZhiZhang" },
          user: {
            id: toBase64Url(Buffer.from(auth.user.id, "utf8")),
            name: auth.user.username,
            displayName: auth.user.display_name,
          },
          pubKeyCredParams: [
            { type: "public-key", alg: -7 },
            { type: "public-key", alg: -257 },
          ],
          excludeCredentials: existingKeys.map((k) => ({
            type: "public-key",
            id: k.id,
            transports: JSON.parse(k.transports || "[]") as string[],
          })),
          authenticatorSelection: {
            residentKey: "preferred",
            userVerification: "preferred",
          },
          timeout: 60000,
          attestation: "none",
        },
      });
      return;
    }

    if (pathname === "/api/v1/me/passkeys/register/verify" && req.method === "POST") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const body = await readJsonBody(req);
      const challengeId = String(body.challengeId || "");
      const label = (typeof body.label === "string" && body.label.trim() ? body.label.trim() : "通行密钥 Passkey").slice(0, 48);
      const credential = (body.credential || {}) as {
        id?: string;
        transports?: string[];
        response?: { clientDataJSON?: string; attestationObject?: string };
      };
      const ch = consumeChallenge(challengeId, "register");
      if (ch.user_id !== auth.user.id) {
        sendJson(res, 403, { error: "Challenge 与当前用户不匹配" });
        return;
      }
      const verified = verifyWebAuthnRegistration({
        credentialId: String(credential.id || ""),
        clientDataJSON: String(credential.response?.clientDataJSON || ""),
        attestationObject: String(credential.response?.attestationObject || ""),
        expectedChallenge: ch.challenge,
        expectedOrigin: ch.origin,
        expectedRpId: ch.rp_id,
      });
      const transportsJson = JSON.stringify(Array.isArray(credential.transports) ? credential.transports : []);
      const now = new Date().toISOString();
      db.prepare(
        `INSERT INTO user_passkeys (id, user_id, label, public_key_spki, alg, sign_count, transports, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
      ).run(
        verified.credentialId,
        auth.user.id,
        label,
        verified.publicKeySpkiPem,
        verified.alg,
        verified.signCount,
        transportsJson,
        now,
      );
      writeAudit(auth.user.username, "register_passkey", label, verified.credentialId.slice(0, 12));
      sendJson(res, 201, {
        ok: true,
        passkey: { id: verified.credentialId, label, alg: verified.alg, createdAt: now, lastUsedAt: "" },
      });
      return;
    }

    const deletePasskeyMatch = pathname.match(/^\/api\/v1\/me\/passkeys\/([^/]+)$/);
    if (deletePasskeyMatch && req.method === "DELETE") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const credId = decodeURIComponent(deletePasskeyMatch[1]);
      db.prepare("DELETE FROM user_passkeys WHERE id = ? AND user_id = ?").run(credId, auth.user.id);
      writeAudit(auth.user.username, "delete_passkey", credId.slice(0, 12));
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
      const bindRateKey = `sync_fail:${vaultId}:${getClientIp(req)}`;
      if (checkRateBucket(bindRateKey, 10) > 0) {
        sendJson(res, 429, { error: "Sync Token 连续校验失败过多，请 15 分钟后再试" });
        return;
      }
      if (!(await verifyToken(syncToken, existing.auth_salt, existing.auth_hash)) && !(auth.user.role === "admin" && existing.owner_user_id === "")) {
        hitRateBucket(bindRateKey, 15 * 60_000);
        sendJson(res, 403, { error: "访问令牌 (Sync Token) 不匹配" });
        return;
      }
      clearRateBucket(bindRateKey);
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
      if (customToken.length > 0 && customToken.length < 12) {
        sendJson(res, 400, { error: "自定义 Sync Token 至少需要 12 位（留空将自动生成高强度令牌）" });
        return;
      }
      const nextToken = customToken.length >= 12 ? customToken : `zzk_${crypto.randomBytes(16).toString("hex")}`;
      const saltHex = crypto.randomBytes(16).toString("hex");
      const hashHex = (await hashSecret(nextToken, saltHex)).toString("hex");
      db.prepare("UPDATE vaults SET auth_salt = ?, auth_hash = ? WHERE vault_id = ?").run(saltHex, hashHex, vaultId);
      writeAudit(auth.user.username, "rotate_sync_token", vaultId, "Mobile Sync Token rotated");
      sendJson(res, 200, { ok: true, vaultId, syncToken: nextToken });
      return;
    }

    const deleteMyVaultMatch = pathname.match(/^\/api\/v1\/me\/vaults\/([^/]+)$/);
    if (deleteMyVaultMatch && req.method === "DELETE") {
      const auth = resolveAuth(req);
      if (auth.kind !== "session") {
        sendJson(res, 401, { error: "请先登录账号" });
        return;
      }
      const vaultId = decodeURIComponent(deleteMyVaultMatch[1]);
      if (vaultId === auth.user.default_vault_id) {
        sendJson(res, 400, { error: "不能删除当前账号的主默认账本" });
        return;
      }
      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;
      if (!existing || existing.owner_user_id !== auth.user.id) {
        sendJson(res, 404, { error: "账本不存在或无权操作" });
        return;
      }
      db.prepare("DELETE FROM vault_snapshots WHERE vault_id = ?").run(vaultId);
      db.prepare("DELETE FROM vaults WHERE vault_id = ?").run(vaultId);
      writeAudit(auth.user.username, "delete_secondary_vault", vaultId, "Consolidated into primary vault");
      sendJson(res, 200, { ok: true, vaults: listUserVaultsAndAutoClaim(auth.user) });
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
        const totps = db
          .prepare("SELECT user_id FROM user_totp WHERE enabled = 1")
          .all() as Array<{ user_id: string }>;
        const pkCounts = db
          .prepare("SELECT user_id, COUNT(*) as cnt FROM user_passkeys GROUP BY user_id")
          .all() as Array<{ user_id: string; cnt: number }>;
        const countMap = new Map(counts.map((c) => [c.owner_user_id, c.cnt]));
        const totpSet = new Set(totps.map((t) => t.user_id));
        const pkMap = new Map(pkCounts.map((p) => [p.user_id, p.cnt]));
        sendJson(res, 200, {
          users: users.map((u) => ({
            ...sanitizeUser(u),
            vaultCount: countMap.get(u.id) || 0,
            totpEnabled: totpSet.has(u.id),
            passkeyCount: pkMap.get(u.id) || 0,
          })),
        });
        return;
      }

      const adminReset2faMatch = pathname.match(/^\/api\/v1\/admin\/users\/([^/]+)\/reset-2fa$/);
      if (adminReset2faMatch && req.method === "POST") {
        const targetId = decodeURIComponent(adminReset2faMatch[1]);
        const targetUser = db.prepare("SELECT username FROM users WHERE id = ?").get(targetId) as { username: string } | undefined;
        if (!targetUser) {
          sendJson(res, 404, { error: "用户不存在" });
          return;
        }
        db.prepare("DELETE FROM user_totp WHERE user_id = ?").run(targetId);
        db.prepare("DELETE FROM auth_pending_2fa WHERE user_id = ?").run(targetId);
        writeAudit(auth.user.username, "admin_reset_2fa", targetUser.username);
        sendJson(res, 200, { ok: true });
        return;
      }

      if (pathname === "/api/v1/admin/users" && req.method === "POST") {
        const body = await readJsonBody(req);
        const role: UserRole = body.role === "admin" ? "admin" : "user";
        const created = await createUserRecord({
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
            const hash = (await hashSecret(body.resetPassword, salt)).toString("hex");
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
          db.prepare("DELETE FROM user_totp WHERE user_id = ?").run(targetId);
          db.prepare("DELETE FROM user_passkeys WHERE user_id = ?").run(targetId);
          db.prepare("DELETE FROM webauthn_challenges WHERE user_id = ?").run(targetId);
          db.prepare("DELETE FROM auth_pending_2fa WHERE user_id = ?").run(targetId);
          db.prepare("DELETE FROM user_key_bundles WHERE user_id = ?").run(targetId);
          db.prepare("DELETE FROM auth_recovery_tickets WHERE user_id = ?").run(targetId);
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
      const histRateKey = `sync_fail:${vaultId}:${getClientIp(req)}`;
      if (auth.kind === "sync_token" && checkRateBucket(histRateKey, 10) > 0) {
        sendJson(res, 429, { error: "Sync Token 连续校验失败过多，请 15 分钟后再试" });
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
          : await verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
      if (!authorized) {
        if (auth.kind === "sync_token") hitRateBucket(histRateKey, 15 * 60_000);
        sendJson(res, 403, { error: "Invalid sync access token" });
        return;
      }
      if (auth.kind === "sync_token") clearRateBucket(histRateKey);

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

      const syncRateKey = `sync_fail:${vaultId}:${getClientIp(req)}`;
      if (auth.kind === "sync_token" && checkRateBucket(syncRateKey, 10) > 0) {
        sendJson(res, 429, { error: "Sync Token 连续校验失败过多，请 15 分钟后再试" });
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
            : await verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
        if (!authorized) {
          if (auth.kind === "sync_token") hitRateBucket(syncRateKey, 15 * 60_000);
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        if (auth.kind === "sync_token") clearRateBucket(syncRateKey);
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
            const adminInitialized =
              (db.prepare("SELECT COUNT(*) as cnt FROM users WHERE role = 'admin'").get() as { cnt: number }).cnt > 0;
            if (adminInitialized && !settings.autoDiscoverNewVaults) {
              sendJson(res, 403, { error: "服务端已关闭匿名新建账本，请先登录账号" });
              return;
            }
            if (auth.token.length < 8) {
              sendJson(res, 400, { error: "新建账本的 Sync Token 长度至少需要 8 位" });
              return;
            }
            const unownedIpKey = `create_unowned_ip:${getClientIp(req)}`;
            if (checkRateBucket(unownedIpKey, 5) > 0) {
              sendJson(res, 429, { error: "新建账本请求过于频繁，请稍后再试" });
              return;
            }
            const unownedCount = (
              db.prepare("SELECT COUNT(*) as cnt FROM vaults WHERE owner_user_id = ''").get() as { cnt: number }
            ).cnt;
            if (unownedCount >= MAX_UNOWNED_VAULTS) {
              sendJson(res, 403, { error: "待认领账本数量已达上限，请先登录账号绑定或清理" });
              return;
            }
            hitRateBucket(unownedIpKey, 15 * 60_000);
            tokenToHash = auth.token;
          }

          const saltHex = crypto.randomBytes(16).toString("hex");
          const hashHex = (await hashSecret(tokenToHash, saltHex)).toString("hex");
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
            : await verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
        if (!authorized) {
          if (auth.kind === "sync_token") hitRateBucket(syncRateKey, 15 * 60_000);
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        if (auth.kind === "sync_token") clearRateBucket(syncRateKey);

        if (!forceOverwrite && expectedVersion !== existing.version) {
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
            : await verifyToken(auth.token, existing.auth_salt, existing.auth_hash);
        if (!authorized) {
          if (auth.kind === "sync_token") hitRateBucket(syncRateKey, 15 * 60_000);
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        if (auth.kind === "sync_token") clearRateBucket(syncRateKey);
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

    serveStatic(pathname, res, req);
  } catch (err) {
    if (err instanceof HttpError) {
      sendJson(res, err.status, { error: err.message }, req);
      return;
    }
    const rawMsg = err instanceof Error ? err.message : "Internal server error";
    if (rawMsg === "Payload too large") {
      sendJson(res, 413, { error: rawMsg }, req);
      return;
    }
    if (rawMsg === "Invalid JSON body") {
      sendJson(res, 400, { error: rawMsg }, req);
      return;
    }
    console.error("[zhizhang-cloud] Unhandled error:", err);
    sendJson(res, 500, { error: "服务器内部处理错误" }, req);
  }
});

if (process.argv[1] && path.resolve(process.argv[1]) === path.resolve(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1"))) {
  server.listen(PORT, HOST, () => {
    console.log(`ZhiZhang E2EE Cloud Server listening on http://${HOST}:${PORT}`);
  });
}

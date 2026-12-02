import http from "node:http";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";

const PORT = Number(process.env.PORT || 8787);
const HOST = process.env.HOST || "0.0.0.0";
const DATA_DIR = path.resolve(process.env.DATA_DIR || "./data");
const STATIC_DIR = path.resolve(process.env.WEB_DIST_DIR || "../web/dist");
const MAX_BODY_BYTES = Number(process.env.MAX_BODY_BYTES || 20 * 1024 * 1024);
const MAX_SNAPSHOTS_PER_VAULT = 12;
const ALLOWED_ORIGIN = process.env.CORS_ORIGIN || "*";

fs.mkdirSync(DATA_DIR, { recursive: true });
const dbPath = path.join(DATA_DIR, "zhizhang-sync.db");
export const db = new DatabaseSync(dbPath);

db.exec(`
  PRAGMA journal_mode = WAL;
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
    cipher_text TEXT NOT NULL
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
  CREATE INDEX IF NOT EXISTS idx_snapshots_vault ON vault_snapshots(vault_id, version DESC);
`);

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
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
}

function sendJson(res: http.ServerResponse, status: number, body: unknown): void {
  setCorsHeaders(res);
  const json = JSON.stringify(body);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
  });
  res.end(json);
}

function hashToken(token: string, saltHex: string): Buffer {
  return crypto.scryptSync(token, Buffer.from(saltHex, "hex"), 32);
}

function verifyToken(token: string, saltHex: string, expectedHex: string): boolean {
  const actual = hashToken(token, saltHex);
  const expected = Buffer.from(expectedHex, "hex");
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

function extractBearerToken(req: http.IncomingMessage): string {
  const raw = req.headers.authorization || "";
  if (raw.toLowerCase().startsWith("bearer ")) {
    return raw.slice(7).trim();
  }
  return "";
}

function isValidVaultId(id: string): boolean {
  return /^[a-zA-Z0-9._-]{3,64}$/.test(id);
}

function readJsonBody(req: http.IncomingMessage): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = [];
    let total = 0;
    req.on("data", (chunk: Buffer) => {
      total += chunk.length;
      if (total > MAX_BODY_BYTES) {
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
  INSERT INTO vaults (vault_id, auth_salt, auth_hash, version, format, updated_at, client_device, entry_count, checksum_sha256, cipher_text)
  VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
`);
const stmtUpdateVault = db.prepare(`
  UPDATE vaults
  SET version = ?, format = ?, updated_at = ?, client_device = ?, entry_count = ?, checksum_sha256 = ?, cipher_text = ?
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
const stmtGetSnapshot = db.prepare(`
  SELECT * FROM vault_snapshots WHERE vault_id = ? AND version = ?
`);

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

    if (pathname === "/api/v1/health" && req.method === "GET") {
      sendJson(res, 200, {
        ok: true,
        service: "zhizhang-cloud-sync",
        protocol: "cx2-e2ee",
        timestamp: new Date().toISOString(),
      });
      return;
    }

    const historyMatch = pathname.match(/^\/api\/v1\/vaults\/([^/]+)\/history(?:\/(\d+))?$/);
    if (historyMatch) {
      const vaultId = decodeURIComponent(historyMatch[1]);
      const snapVersion = historyMatch[2] ? Number(historyMatch[2]) : null;
      if (!isValidVaultId(vaultId)) {
        sendJson(res, 400, { error: "Invalid vaultId format (3-64 chars: a-zA-Z0-9._-)" });
        return;
      }
      const token = extractBearerToken(req);
      if (token.length < 4) {
        sendJson(res, 401, { error: "Missing or too short sync access token" });
        return;
      }
      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;
      if (!existing) {
        sendJson(res, 404, { error: "Vault not found" });
        return;
      }
      if (!verifyToken(token, existing.auth_salt, existing.auth_hash)) {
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

    const vaultMatch = pathname.match(/^\/api\/v1\/vaults\/([^/]+)$/);
    if (vaultMatch) {
      const vaultId = decodeURIComponent(vaultMatch[1]);
      if (!isValidVaultId(vaultId)) {
        sendJson(res, 400, { error: "Invalid vaultId format (3-64 chars: a-zA-Z0-9._-)" });
        return;
      }

      const token = extractBearerToken(req);
      if (token.length < 4) {
        sendJson(res, 401, { error: "Sync access token required (min 4 chars)" });
        return;
      }

      const existing = stmtGetVault.get(vaultId) as VaultRow | undefined;

      if (req.method === "GET") {
        if (!existing) {
          sendJson(res, 404, { error: "Vault not found on cloud" });
          return;
        }
        if (!verifyToken(token, existing.auth_salt, existing.auth_hash)) {
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        sendJson(res, 200, formatVaultResponse(existing));
        return;
      }

      if (req.method === "PUT") {
        const body = await readJsonBody(req);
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
        const checksumSha256 = crypto.createHash("sha256").update(cipherText).digest("hex");
        const expectedVersion =
          typeof body.expectedVersion === "number" && Number.isFinite(body.expectedVersion)
            ? Math.floor(body.expectedVersion)
            : null;
        const forceOverwrite = body.force === true;

        if (!existing) {
          const saltHex = crypto.randomBytes(16).toString("hex");
          const hashHex = hashToken(token, saltHex).toString("hex");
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
          sendJson(res, 201, formatVaultResponse(created));
          return;
        }

        if (!verifyToken(token, existing.auth_salt, existing.auth_hash)) {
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

        const nextVersion = existing.version + 1;
        stmtUpdateVault.run(
          nextVersion,
          format,
          updatedAt,
          clientDevice,
          entryCount,
          checksumSha256,
          cipherText,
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
        stmtTrimSnapshots.run(vaultId, vaultId, MAX_SNAPSHOTS_PER_VAULT);

        const updated = stmtGetVault.get(vaultId) as unknown as VaultRow;
        sendJson(res, 200, formatVaultResponse(updated));
        return;
      }

      if (req.method === "DELETE") {
        if (!existing) {
          sendJson(res, 404, { error: "Vault not found" });
          return;
        }
        if (!verifyToken(token, existing.auth_salt, existing.auth_hash)) {
          sendJson(res, 403, { error: "Invalid sync access token" });
          return;
        }
        db.prepare("DELETE FROM vault_snapshots WHERE vault_id = ?").run(vaultId);
        db.prepare("DELETE FROM vaults WHERE vault_id = ?").run(vaultId);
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

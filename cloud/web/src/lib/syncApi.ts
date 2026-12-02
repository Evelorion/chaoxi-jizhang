import type { LedgerBook } from "../types/ledger";
import { decryptCx2ToBook, encryptBookToCx2, normalizeBook } from "./vaultCipher";

export interface CloudVaultRecord {
  vaultId: string;
  version: number;
  format: string;
  updatedAt: string;
  clientDevice: string;
  entryCount: number;
  checksumSha256: string;
  cipherText: string;
}

export interface CloudSnapshotMeta {
  version: number;
  updatedAt: string;
  clientDevice: string;
  entryCount: number;
  checksumSha256: string;
}

export interface SyncConnection {
  serverUrl: string;
  vaultId: string;
  syncToken: string;
  passphrase: string;
}

function cleanBaseUrl(serverUrl: string): string {
  const trimmed = serverUrl.trim().replace(/\/+$/, "");
  return trimmed || window.location.origin;
}

export async function checkServerHealth(serverUrl: string): Promise<{ ok: boolean; protocol?: string; timestamp?: string }> {
  const base = cleanBaseUrl(serverUrl);
  const res = await fetch(`${base}/api/v1/health`);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

export async function pullCloudVault(conn: SyncConnection): Promise<{ record: CloudVaultRecord; book: LedgerBook }> {
  const base = cleanBaseUrl(conn.serverUrl);
  const res = await fetch(`${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}`, {
    headers: {
      Authorization: `Bearer ${conn.syncToken}`,
    },
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(body.error || `拉取失败 (HTTP ${res.status})`);
  }
  const record = body as CloudVaultRecord;
  const book = await decryptCx2ToBook(record.cipherText, conn.passphrase);
  return { record, book };
}

export async function pushCloudVault(
  conn: SyncConnection,
  book: LedgerBook,
  expectedVersion: number | null,
  force = false,
): Promise<{ conflict?: CloudVaultRecord; record?: CloudVaultRecord }> {
  const base = cleanBaseUrl(conn.serverUrl);
  const updatedBook: LedgerBook = {
    ...book,
    updatedAt: new Date().toISOString(),
  };
  const cipherText = await encryptBookToCx2(updatedBook, conn.passphrase);
  const res = await fetch(`${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${conn.syncToken}`,
    },
    body: JSON.stringify({
      format: "chaoxi.encrypted_backup.v2",
      updatedAt: updatedBook.updatedAt,
      clientDevice: "Web · 知账工作台",
      entryCount: updatedBook.entries.length,
      expectedVersion,
      force,
      cipherText,
    }),
  });
  const body = await res.json().catch(() => ({}));
  if (res.status === 409 && body.latest) {
    return { conflict: body.latest as CloudVaultRecord };
  }
  if (!res.ok) {
    throw new Error(body.error || `推送失败 (HTTP ${res.status})`);
  }
  return { record: body as CloudVaultRecord };
}

export async function listVaultHistory(conn: SyncConnection): Promise<{ currentVersion: number; snapshots: CloudSnapshotMeta[] }> {
  const base = cleanBaseUrl(conn.serverUrl);
  const res = await fetch(`${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}/history`, {
    headers: { Authorization: `Bearer ${conn.syncToken}` },
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(body.error || `获取历史失败 (HTTP ${res.status})`);
  return body;
}

export async function restoreVaultSnapshot(conn: SyncConnection, version: number): Promise<{ record: CloudVaultRecord; book: LedgerBook }> {
  const base = cleanBaseUrl(conn.serverUrl);
  const res = await fetch(`${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}/history/${version}`, {
    headers: { Authorization: `Bearer ${conn.syncToken}` },
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(body.error || `恢复快照失败 (HTTP ${res.status})`);
  const record = body as CloudVaultRecord;
  const book = await decryptCx2ToBook(record.cipherText, conn.passphrase);
  return { record, book };
}

function mergeById<T extends { id: string }>(local: T[], remote: T[]): T[] {
  const map = new Map<string, T>();
  for (const item of remote) map.set(item.id, item);
  for (const item of local) map.set(item.id, item);
  return Array.from(map.values());
}

/**
 * Bidirectional E2EE merge: keeps union of entries, budgets, goals, subscriptions,
 * accounts, rules, and custom categories; resolves entry conflicts via manualOverrideFields / timestamps.
 */
export function mergeLedgerBooks(local: LedgerBook, remote: LedgerBook): LedgerBook {
  const entryMap = new Map(remote.entries.map((e) => [e.id, e]));
  for (const l of local.entries) {
    const r = entryMap.get(l.id);
    if (!r) {
      entryMap.set(l.id, l);
      continue;
    }
    const lManual = l.manualOverrideFields?.length || 0;
    const rManual = r.manualOverrideFields?.length || 0;
    const lTime = l.autoPostedAtMillis || Date.parse(l.occurredAt) || 0;
    const rTime = r.autoPostedAtMillis || Date.parse(r.occurredAt) || 0;
    if (lManual > rManual || (lManual === rManual && lTime >= rTime)) {
      entryMap.set(l.id, l);
    }
  }

  const mergedEntries = Array.from(entryMap.values()).sort(
    (a, b) => (Date.parse(b.occurredAt) || 0) - (Date.parse(a.occurredAt) || 0),
  );

  return normalizeBook({
    ...remote,
    ...local,
    updatedAt: new Date().toISOString(),
    entries: mergedEntries,
    budgets: mergeById(local.budgets, remote.budgets),
    goals: mergeById(local.goals, remote.goals),
    subscriptions: mergeById(local.subscriptions, remote.subscriptions),
    assetAccounts: mergeById(local.assetAccounts, remote.assetAccounts),
    customRules: mergeById(local.customRules || [], remote.customRules || []),
    merchantCategories: {
      ...(remote.merchantCategories || {}),
      ...(local.merchantCategories || {}),
    },
    settings: {
      ...remote.settings,
      ...local.settings,
      customCategories: mergeById(
        local.settings?.customCategories || [],
        remote.settings?.customCategories || [],
      ),
      autoCurrencyRates: {
        ...(remote.settings?.autoCurrencyRates || {}),
        ...(local.settings?.autoCurrencyRates || {}),
      },
      currencyRates: {
        ...(remote.settings?.currencyRates || {}),
        ...(local.settings?.currencyRates || {}),
      },
    },
  });
}

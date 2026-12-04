import type { LedgerBook } from "../types/ledger";
import { decryptCx2ToBook, encryptBookToCx2, normalizeBook } from "./vaultCipher";

export type UserRole = "admin" | "user";

export interface KeyBundleSummary {
  wrappedByPassword: string;
  keyVersion: number;
  updatedAt: string;
}

export interface KeyBundleUpload {
  wrappedByPassword: string;
  wrappedByRecovery: string;
  recoveryAuthToken: string;
}

export interface CloudUser {
  id: string;
  username: string;
  displayName: string;
  role: UserRole;
  disabled: boolean;
  defaultVaultId: string;
  maxVaults: number;
  maxSnapshots: number;
  hasKeyBundle?: boolean;
  createdAt: string;
  lastLoginAt: string;
  vaultCount?: number;
  totpEnabled?: boolean;
  passkeyCount?: number;
}

export interface PasskeyItem {
  id: string;
  label: string;
  alg: number;
  createdAt: string;
  lastUsedAt: string;
}

export interface SessionItem {
  id: string;
  userAgent: string;
  ip: string;
  createdAt: string;
  expiresAt: string;
  isCurrent: boolean;
}

export interface SecuritySummary {
  totpEnabled: boolean;
  recoveryRemaining: number;
  passkeys: PasskeyItem[];
}

export interface AuthSessionPayload {
  sessionToken: string;
  user: CloudUser;
  vaults: CloudVaultMeta[];
  keyBundle?: KeyBundleSummary | null;
}

export interface LoginResult {
  requires2fa?: boolean;
  pendingTicket?: string;
  sessionToken?: string;
  user: CloudUser;
  vaults?: CloudVaultMeta[];
  keyBundle?: KeyBundleSummary | null;
}

export interface CloudVaultMeta {
  vaultId: string;
  ownerUserId: string;
  ownerUsername: string;
  version: number;
  format: string;
  updatedAt: string;
  clientDevice: string;
  entryCount: number;
  cipherBytes: number;
  checksumSha256: string;
}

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

export interface BootstrapStatus {
  initialized: boolean;
  allowSelfRegistration: boolean;
  autoDiscoverNewVaults: boolean;
}

export interface SystemSettings {
  allowSelfRegistration: boolean;
  autoDiscoverNewVaults: boolean;
  maxUploadMb: number;
}

export interface AuditLogEntry {
  id: number;
  ts: string;
  actor: string;
  action: string;
  target: string;
  detail: string;
}

export interface AdminOverview {
  stats: {
    totalUsers: number;
    adminUsers: number;
    disabledUsers: number;
    totalVaults: number;
    totalEntries: number;
    totalCipherBytes: number;
    totalSnapshots: number;
  };
  settings: SystemSettings;
  auditLogs: AuditLogEntry[];
}

export interface SyncConnection {
  serverUrl: string;
  vaultId: string;
  syncToken: string;
  passphrase: string;
  sessionToken?: string;
  user?: CloudUser;
}

function cleanBaseUrl(serverUrl: string): string {
  const trimmed = serverUrl.trim().replace(/\/+$/, "");
  return trimmed || window.location.origin;
}

function authTokenOf(conn: SyncConnection): string {
  return conn.sessionToken?.trim() || conn.syncToken.trim();
}

async function apiJson<T>(url: string, init: RequestInit = {}, bearerToken?: string): Promise<T> {
  const headers: Record<string, string> = {
    ...(init.headers as Record<string, string> | undefined),
  };
  if (bearerToken) headers.Authorization = `Bearer ${bearerToken}`;
  if (init.body && !headers["Content-Type"]) headers["Content-Type"] = "application/json";
  const res = await fetch(url, { ...init, headers });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error((data as { error?: string }).error || `请求失败 (HTTP ${res.status})`);
  }
  return data as T;
}

export async function checkServerHealth(serverUrl: string): Promise<{ ok: boolean; protocol?: string; timestamp?: string }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/health`);
}

export async function fetchAuthBootstrap(serverUrl: string): Promise<BootstrapStatus> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/bootstrap`);
}

export async function setupAdminAccount(
  serverUrl: string,
  params: {
    username: string;
    displayName?: string;
    password: string;
    defaultVaultId?: string;
    keyBundle?: KeyBundleUpload;
  },
): Promise<AuthSessionPayload> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/setup-admin`, {
    method: "POST",
    body: JSON.stringify(params),
  });
}

export async function loginAccount(
  serverUrl: string,
  username: string,
  password: string,
): Promise<LoginResult> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/login`, {
    method: "POST",
    body: JSON.stringify({ username, password }),
  });
}

export async function verify2faLogin(
  serverUrl: string,
  pendingTicket: string,
  code: string,
): Promise<AuthSessionPayload> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/login/2fa`, {
    method: "POST",
    body: JSON.stringify({ pendingTicket, code }),
  });
}

export async function beginPasskeyLogin(
  serverUrl: string,
  username?: string,
): Promise<{
  challengeId: string;
  options: {
    challenge: string;
    rpId: string;
    allowCredentials: Array<{ type: "public-key"; id: string; transports?: string[] }>;
    userVerification: UserVerificationRequirement;
    timeout: number;
  };
}> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/passkey/options`, {
    method: "POST",
    body: JSON.stringify({ username: username || "" }),
  });
}

export async function finishPasskeyLogin(
  serverUrl: string,
  challengeId: string,
  credential: unknown,
): Promise<AuthSessionPayload> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/passkey/verify`, {
    method: "POST",
    body: JSON.stringify({ challengeId, credential }),
  });
}

export async function fetchMySecurity(serverUrl: string, sessionToken: string): Promise<SecuritySummary> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/security`, {}, sessionToken);
}

export async function setupMy2fa(serverUrl: string, sessionToken: string): Promise<{ secret: string; otpauthUri: string }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/2fa/setup`, { method: "POST" }, sessionToken);
}

export async function enableMy2fa(
  serverUrl: string,
  sessionToken: string,
  code: string,
): Promise<{ ok: boolean; recoveryCodes: string[] }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/2fa/enable`, { method: "POST", body: JSON.stringify({ code }) }, sessionToken);
}

export async function disableMy2fa(
  serverUrl: string,
  sessionToken: string,
  params: { password?: string; code?: string },
): Promise<{ ok: boolean }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/2fa/disable`, { method: "POST", body: JSON.stringify(params) }, sessionToken);
}

export async function beginPasskeyRegister(
  serverUrl: string,
  sessionToken: string,
): Promise<{
  challengeId: string;
  options: {
    challenge: string;
    rp: { id: string; name: string };
    user: { id: string; name: string; displayName: string };
    pubKeyCredParams: Array<{ type: "public-key"; alg: number }>;
    excludeCredentials: Array<{ type: "public-key"; id: string; transports?: string[] }>;
    authenticatorSelection: AuthenticatorSelectionCriteria;
    timeout: number;
    attestation: AttestationConveyancePreference;
  };
}> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/passkeys/register/options`, { method: "POST" }, sessionToken);
}

export async function finishPasskeyRegister(
  serverUrl: string,
  sessionToken: string,
  challengeId: string,
  label: string,
  credential: unknown,
): Promise<{ ok: boolean; passkey: PasskeyItem }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/me/passkeys/register/verify`,
    { method: "POST", body: JSON.stringify({ challengeId, label, credential }) },
    sessionToken,
  );
}

export async function deleteMyPasskey(serverUrl: string, sessionToken: string, id: string): Promise<void> {
  await apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/passkeys/${encodeURIComponent(id)}`, { method: "DELETE" }, sessionToken);
}

export async function adminResetUser2fa(serverUrl: string, sessionToken: string, userId: string): Promise<void> {
  await apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/admin/users/${encodeURIComponent(userId)}/reset-2fa`,
    { method: "POST" },
    sessionToken,
  );
}

export async function fetchMySessions(serverUrl: string, sessionToken: string): Promise<{ sessions: SessionItem[] }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/sessions`, {}, sessionToken);
}

export async function revokeOtherSessions(serverUrl: string, sessionToken: string): Promise<void> {
  await apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/sessions/revoke-others`, { method: "POST" }, sessionToken);
}

export async function revokeSingleSession(serverUrl: string, sessionToken: string, id: string): Promise<void> {
  await apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/sessions/${encodeURIComponent(id)}`, { method: "DELETE" }, sessionToken);
}

export async function registerAccount(
  serverUrl: string,
  params: { username: string; displayName?: string; password: string; keyBundle?: KeyBundleUpload },
): Promise<AuthSessionPayload> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/register`, {
    method: "POST",
    body: JSON.stringify(params),
  });
}

export async function fetchRecoveryKeyBundle(
  serverUrl: string,
  username: string,
  recoveryAuthToken: string,
): Promise<{ recoveryTicket: string; wrappedByRecovery: string; keyVersion: number }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/recovery/fetch`, {
    method: "POST",
    body: JSON.stringify({ username, recoveryAuthToken }),
  });
}

export async function completeRecoveryPasswordReset(
  serverUrl: string,
  params: { recoveryTicket: string; newPassword: string; wrappedByPassword: string },
): Promise<{ ok: boolean; username: string }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/recovery/complete`, {
    method: "POST",
    body: JSON.stringify(params),
  });
}

export async function updateMyKeyBundle(
  serverUrl: string,
  sessionToken: string,
  params: { currentPassword?: string; keyBundle: KeyBundleUpload },
): Promise<{ ok: boolean; user: CloudUser; keyBundle: KeyBundleSummary | null }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/me/key-bundle`,
    { method: "POST", body: JSON.stringify(params) },
    sessionToken,
  );
}

export async function fetchMyProfile(
  serverUrl: string,
  sessionToken: string,
): Promise<{ user: CloudUser; vaults: CloudVaultMeta[]; autoDiscoverNewVaults: boolean; keyBundle?: KeyBundleSummary | null }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/me`, {}, sessionToken);
}

export async function fetchMyVaults(serverUrl: string, sessionToken: string): Promise<{ vaults: CloudVaultMeta[] }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/me/vaults`, {}, sessionToken);
}

export async function deleteMySecondaryVault(
  serverUrl: string,
  sessionToken: string,
  vaultId: string,
): Promise<{ ok: boolean; vaults: CloudVaultMeta[] }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/me/vaults/${encodeURIComponent(vaultId)}`,
    { method: "DELETE" },
    sessionToken,
  );
}

export async function bindVaultToAccount(
  serverUrl: string,
  sessionToken: string,
  vaultId: string,
  syncToken: string,
): Promise<{ ok: boolean; vaults: CloudVaultMeta[] }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/me/vaults/bind`,
    { method: "POST", body: JSON.stringify({ vaultId, syncToken }) },
    sessionToken,
  );
}

export async function rotateVaultSyncToken(
  serverUrl: string,
  sessionToken: string,
  vaultId: string,
  customToken?: string,
): Promise<{ ok: boolean; vaultId: string; syncToken: string }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/me/vaults/${encodeURIComponent(vaultId)}/sync-token`,
    { method: "POST", body: JSON.stringify({ syncToken: customToken }) },
    sessionToken,
  );
}

export async function changeOwnPassword(
  serverUrl: string,
  sessionToken: string,
  oldPassword: string,
  newPassword: string,
  wrappedByPassword?: string,
): Promise<{ ok: boolean }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/me/password`,
    { method: "POST", body: JSON.stringify({ oldPassword, newPassword, wrappedByPassword }) },
    sessionToken,
  );
}

export async function logoutAccount(serverUrl: string, sessionToken: string): Promise<void> {
  await apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/auth/logout`, { method: "POST" }, sessionToken).catch(() => {});
}

// ── Admin Console APIs ───────────────────────────────────────────────────
export async function fetchAdminOverview(serverUrl: string, sessionToken: string): Promise<AdminOverview> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/admin/overview`, {}, sessionToken);
}

export async function fetchAdminUsers(serverUrl: string, sessionToken: string): Promise<{ users: CloudUser[] }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/admin/users`, {}, sessionToken);
}

export async function adminCreateUser(
  serverUrl: string,
  sessionToken: string,
  params: { username: string; displayName?: string; password: string; role: UserRole; maxVaults?: number },
): Promise<{ user: CloudUser }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/admin/users`, { method: "POST", body: JSON.stringify(params) }, sessionToken);
}

export async function adminUpdateUser(
  serverUrl: string,
  sessionToken: string,
  userId: string,
  patch: { displayName?: string; role?: UserRole; disabled?: boolean; maxVaults?: number; maxSnapshots?: number; resetPassword?: string },
): Promise<{ user: CloudUser }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/admin/users/${encodeURIComponent(userId)}`,
    { method: "PATCH", body: JSON.stringify(patch) },
    sessionToken,
  );
}

export async function adminDeleteUser(serverUrl: string, sessionToken: string, userId: string): Promise<void> {
  await apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/admin/users/${encodeURIComponent(userId)}`,
    { method: "DELETE" },
    sessionToken,
  );
}

export async function fetchAdminVaults(serverUrl: string, sessionToken: string): Promise<{ vaults: CloudVaultMeta[] }> {
  return apiJson(`${cleanBaseUrl(serverUrl)}/api/v1/admin/vaults`, {}, sessionToken);
}

export async function adminAssignVault(
  serverUrl: string,
  sessionToken: string,
  vaultId: string,
  ownerUserId: string,
): Promise<void> {
  await apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/admin/vaults/${encodeURIComponent(vaultId)}/assign`,
    { method: "POST", body: JSON.stringify({ ownerUserId }) },
    sessionToken,
  );
}

export async function adminDeleteVault(serverUrl: string, sessionToken: string, vaultId: string): Promise<void> {
  await apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/admin/vaults/${encodeURIComponent(vaultId)}`,
    { method: "DELETE" },
    sessionToken,
  );
}

export async function adminUpdateSettings(
  serverUrl: string,
  sessionToken: string,
  settings: Partial<SystemSettings>,
): Promise<{ settings: SystemSettings }> {
  return apiJson(
    `${cleanBaseUrl(serverUrl)}/api/v1/admin/settings`,
    { method: "PUT", body: JSON.stringify(settings) },
    sessionToken,
  );
}

// ── E2EE Vault Read / Write / History ────────────────────────────────────
export async function pullCloudVault(conn: SyncConnection): Promise<{ record: CloudVaultRecord; book: LedgerBook }> {
  const base = cleanBaseUrl(conn.serverUrl);
  const record = await apiJson<CloudVaultRecord>(
    `${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}`,
    {},
    authTokenOf(conn),
  );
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
      Authorization: `Bearer ${authTokenOf(conn)}`,
    },
    body: JSON.stringify({
      format: "chaoxi.encrypted_backup.v2",
      updatedAt: updatedBook.updatedAt,
      clientDevice: conn.user ? `Web · ${conn.user.displayName}` : "Web · 知账工作台",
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
  return apiJson(
    `${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}/history`,
    {},
    authTokenOf(conn),
  );
}

export async function restoreVaultSnapshot(conn: SyncConnection, version: number): Promise<{ record: CloudVaultRecord; book: LedgerBook }> {
  const base = cleanBaseUrl(conn.serverUrl);
  const record = await apiJson<CloudVaultRecord>(
    `${base}/api/v1/vaults/${encodeURIComponent(conn.vaultId)}/history/${version}`,
    {},
    authTokenOf(conn),
  );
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

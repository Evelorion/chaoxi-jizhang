import type { EncryptedBackupEnvelope, LedgerBook } from "../types/ledger";
import { createEmptyBook } from "../types/ledger";

const CX2_PREFIX = "cx2:";
const PBKDF2_ITERATIONS = 210_000;
const SALT_LENGTH = 16;
const IV_LENGTH = 12;

function getSubtle(): SubtleCrypto {
  const subtle = globalThis.crypto?.subtle;
  if (!subtle) {
    throw new Error("当前浏览器环境不支持 WebCrypto（请使用 HTTPS 或 localhost 访问）");
  }
  return subtle;
}

function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

function base64ToBytes(base64: string): Uint8Array {
  const binary = atob(base64.trim());
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

async function deriveAesKey(passphrase: string, salt: Uint8Array, usage: KeyUsage[]): Promise<CryptoKey> {
  const subtle = getSubtle();
  const encoder = new TextEncoder();
  const baseKey = await subtle.importKey(
    "raw",
    encoder.encode(passphrase),
    { name: "PBKDF2" },
    false,
    ["deriveKey"],
  );
  return subtle.deriveKey(
    {
      name: "PBKDF2",
      salt: salt as BufferSource,
      iterations: PBKDF2_ITERATIONS,
      hash: "SHA-256",
    },
    baseKey,
    { name: "AES-GCM", length: 256 },
    false,
    usage,
  );
}

/**
 * Matches Android VaultCipher.kt (`cx2:` PBKDF2-HMAC-SHA256 210k + AES-256-GCM 128-bit tag).
 */
export async function encryptCx2(payloadText: string, passphrase: string): Promise<string> {
  if (!payloadText) throw new Error("明文载荷不能为空");
  if (!passphrase) throw new Error("加密口令不能为空");

  const salt = globalThis.crypto.getRandomValues(new Uint8Array(SALT_LENGTH));
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(IV_LENGTH));
  const key = await deriveAesKey(passphrase, salt, ["encrypt"]);
  const cipherBuffer = await getSubtle().encrypt(
    { name: "AES-GCM", iv: iv as BufferSource, tagLength: 128 },
    key,
    new TextEncoder().encode(payloadText),
  );
  const cipherBytes = new Uint8Array(cipherBuffer);
  const packed = new Uint8Array(SALT_LENGTH + IV_LENGTH + cipherBytes.length);
  packed.set(salt, 0);
  packed.set(iv, SALT_LENGTH);
  packed.set(cipherBytes, SALT_LENGTH + IV_LENGTH);
  return CX2_PREFIX + bytesToBase64(packed);
}

export async function decryptCx2(cipherText: string, passphrase: string): Promise<string> {
  if (!cipherText.startsWith(CX2_PREFIX)) {
    throw new Error("不支持的密文格式（需要 cx2: 端到端密文）");
  }
  if (!passphrase) {
    throw new Error("请输入解密口令");
  }
  const packed = base64ToBytes(cipherText.slice(CX2_PREFIX.length));
  if (packed.length <= SALT_LENGTH + IV_LENGTH + 16) {
    throw new Error("密文长度不完整");
  }
  const salt = packed.subarray(0, SALT_LENGTH);
  const iv = packed.subarray(SALT_LENGTH, SALT_LENGTH + IV_LENGTH);
  const encrypted = packed.subarray(SALT_LENGTH + IV_LENGTH);
  const key = await deriveAesKey(passphrase, salt, ["decrypt"]);
  try {
    const plainBuffer = await getSubtle().decrypt(
      { name: "AES-GCM", iv: iv as BufferSource, tagLength: 128 },
      key,
      encrypted as BufferSource,
    );
    return new TextDecoder().decode(plainBuffer);
  } catch {
    throw new Error("解密失败：口令错误或数据已损坏");
  }
}

export function normalizeBook(raw: Partial<LedgerBook>): LedgerBook {
  const base = createEmptyBook();
  return {
    ...base,
    ...raw,
    entries: Array.isArray(raw.entries) ? raw.entries : [],
    budgets: Array.isArray(raw.budgets) ? raw.budgets : [],
    goals: Array.isArray(raw.goals) ? raw.goals : [],
    subscriptions: Array.isArray(raw.subscriptions) ? raw.subscriptions : [],
    assetAccounts: Array.isArray(raw.assetAccounts) ? raw.assetAccounts : [],
    customRules: Array.isArray(raw.customRules) ? raw.customRules : [],
    settings: {
      ...base.settings,
      ...(raw.settings || {}),
    },
  };
}

export async function encryptBookToCx2(book: LedgerBook, passphrase: string): Promise<string> {
  const payload = JSON.stringify({
    book,
    exportedAt: new Date().toISOString(),
  });
  return encryptCx2(payload, passphrase);
}

export async function decryptCx2ToBook(cipherText: string, passphrase: string): Promise<LedgerBook> {
  const plain = await decryptCx2(cipherText, passphrase);
  const parsed = JSON.parse(plain) as { book?: Partial<LedgerBook> } & Partial<LedgerBook>;
  return normalizeBook(parsed.book ?? parsed);
}

export async function parseBackupFileJson(rawJson: string, passphrase?: string): Promise<LedgerBook> {
  const parsed = JSON.parse(rawJson) as Partial<EncryptedBackupEnvelope> & {
    book?: Partial<LedgerBook>;
  } & Partial<LedgerBook>;

  if (parsed.cipherText && (parsed.format === "chaoxi.encrypted_backup.v2" || parsed.cipherText.startsWith(CX2_PREFIX))) {
    if (!passphrase) {
      throw new Error("NEEDS_PASSPHRASE");
    }
    return decryptCx2ToBook(parsed.cipherText, passphrase);
  }

  return normalizeBook(parsed.book ?? parsed);
}

export async function buildEncryptedBackupEnvelope(book: LedgerBook, passphrase: string): Promise<EncryptedBackupEnvelope> {
  const cipherText = await encryptBookToCx2(book, passphrase);
  return {
    format: "chaoxi.encrypted_backup.v2",
    exportedAt: new Date().toISOString(),
    app: "chaoxi",
    cipherText,
  };
}

// ── Mode 2 Zero-Knowledge Key Envelope & Recovery Private Key ─────────────
const RECOVERY_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

function bytesToBase64Url(bytes: Uint8Array): string {
  return bytesToBase64(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

export function generateMasterKey(): string {
  const raw = globalThis.crypto.getRandomValues(new Uint8Array(32));
  return bytesToBase64Url(raw);
}

export function generateRecoveryKey(): string {
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(40));
  const chars: string[] = [];
  for (let i = 0; i < bytes.length; i++) {
    chars.push(RECOVERY_ALPHABET[bytes[i] % RECOVERY_ALPHABET.length]);
  }
  const groups: string[] = [];
  for (let i = 0; i < chars.length; i += 5) {
    groups.push(chars.slice(i, i + 5).join(""));
  }
  return `ZZRK-${groups.join("-")}`;
}

export function normalizeRecoveryKey(raw: string): string {
  const cleaned = raw.trim().toUpperCase().replace(/[^A-Z0-9]/g, "");
  const body = cleaned.startsWith("ZZRK") ? cleaned.slice(4) : cleaned;
  if (body.length < 32) {
    throw new Error("恢复私钥格式不正确（应为 ZZRK- 开头完整私钥）");
  }
  return `ZZRK-${body}`;
}

async function sha256HexClient(text: string): Promise<string> {
  const digest = await getSubtle().digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function derivePasswordWrapSecret(password: string): Promise<string> {
  return sha256HexClient(`zz-local-pass-kek-v1:${password}`);
}

export async function deriveRecoverySecrets(recoveryKey: string): Promise<{
  wrapSecret: string;
  authToken: string;
}> {
  const norm = normalizeRecoveryKey(recoveryKey);
  const [wrapSecret, authToken] = await Promise.all([
    sha256HexClient(`zz-rec-wrap-v1:${norm}`),
    sha256HexClient(`zz-rec-auth-v1:${norm}`),
  ]);
  return { wrapSecret, authToken };
}

export async function wrapMasterKeyWithPassword(masterKey: string, password: string): Promise<string> {
  const secret = await derivePasswordWrapSecret(password);
  return encryptCx2(JSON.stringify({ v: 1, k: masterKey }), secret);
}

export async function unwrapMasterKeyWithPassword(wrappedByPassword: string, password: string): Promise<string> {
  const secret = await derivePasswordWrapSecret(password);
  try {
    const plain = await decryptCx2(wrappedByPassword, secret);
    const parsed = JSON.parse(plain) as { k?: string };
    if (!parsed.k) throw new Error("主密钥载荷损坏");
    return parsed.k;
  } catch {
    throw new Error("无法用登录密码解封本地主密钥");
  }
}

export async function unwrapMasterKeyWithRecoveryKey(wrappedByRecovery: string, recoveryKey: string): Promise<string> {
  const { wrapSecret } = await deriveRecoverySecrets(recoveryKey);
  try {
    const plain = await decryptCx2(wrappedByRecovery, wrapSecret);
    const parsed = JSON.parse(plain) as { k?: string };
    if (!parsed.k) throw new Error("恢复信封载荷损坏");
    return parsed.k;
  } catch {
    throw new Error("恢复私钥解密失败，请核对是否完整输入");
  }
}

export interface GeneratedKeyBundleResult {
  masterKey: string;
  recoveryKey: string;
  bundle: {
    wrappedByPassword: string;
    wrappedByRecovery: string;
    recoveryAuthToken: string;
  };
}

export async function wrapExistingMasterKeyBundle(
  masterKey: string,
  password: string,
): Promise<GeneratedKeyBundleResult> {
  const recoveryKey = generateRecoveryKey();
  const [{ wrapSecret, authToken }, wrappedByPassword] = await Promise.all([
    deriveRecoverySecrets(recoveryKey),
    wrapMasterKeyWithPassword(masterKey, password),
  ]);
  const wrappedByRecovery = await encryptCx2(JSON.stringify({ v: 1, k: masterKey }), wrapSecret);
  return {
    masterKey,
    recoveryKey,
    bundle: {
      wrappedByPassword,
      wrappedByRecovery,
      recoveryAuthToken: authToken,
    },
  };
}

export async function createAccountKeyBundle(password: string): Promise<GeneratedKeyBundleResult> {
  const masterKey = generateMasterKey();
  return wrapExistingMasterKeyBundle(masterKey, password);
}

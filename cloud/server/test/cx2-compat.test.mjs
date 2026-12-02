import assert from "node:assert/strict";
import crypto from "node:crypto";
import test from "node:test";

// Verifies exact cx2: binary layout (salt[16] || iv[12] || AES-256-GCM ciphertext+tag)
// matching app/src/main/kotlin/com/aline/jier/jier/VaultCipher.kt
const subtle = crypto.webcrypto.subtle;

async function encryptCx2NodeWebCrypto(payload, passphrase) {
  const salt = crypto.randomBytes(16);
  const iv = crypto.randomBytes(12);
  const baseKey = await subtle.importKey("raw", Buffer.from(passphrase, "utf8"), { name: "PBKDF2" }, false, ["deriveKey"]);
  const aesKey = await subtle.deriveKey(
    { name: "PBKDF2", salt, iterations: 210_000, hash: "SHA-256" },
    baseKey,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt"],
  );
  const ct = Buffer.from(
    await subtle.encrypt({ name: "AES-GCM", iv, tagLength: 128 }, aesKey, Buffer.from(payload, "utf8")),
  );
  return "cx2:" + Buffer.concat([salt, iv, ct]).toString("base64");
}

function decryptCx2NodeNative(cx2, passphrase) {
  const packed = Buffer.from(cx2.slice(4), "base64");
  const salt = packed.subarray(0, 16);
  const iv = packed.subarray(16, 28);
  const encAndTag = packed.subarray(28);
  const enc = encAndTag.subarray(0, encAndTag.length - 16);
  const tag = encAndTag.subarray(encAndTag.length - 16);
  const key = crypto.pbkdf2Sync(passphrase, salt, 210_000, 32, "sha256");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(enc), decipher.final()]).toString("utf8");
}

test("cx2 WebCrypto encryption matches standard PBKDF2-SHA256 + AES-256-GCM layout", async () => {
  const sample = JSON.stringify({ book: { entries: [{ id: "1", amount: 35.5, merchant: "麦当劳" }] } });
  const encrypted = await encryptCx2NodeWebCrypto(sample, "zhizhang-pass-2026");
  assert.ok(encrypted.startsWith("cx2:"));
  const decrypted = decryptCx2NodeNative(encrypted, "zhizhang-pass-2026");
  assert.equal(decrypted, sample);
});

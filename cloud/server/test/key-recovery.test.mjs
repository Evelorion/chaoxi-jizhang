import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";

const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), "zz-key-recovery-"));
process.env.DATA_DIR = dataDir;
process.env.PORT = "0";
process.env.HOST = "127.0.0.1";

const { server } = await import("../dist/index.js");

const subtle = globalThis.crypto.subtle;

async function sha256Hex(text) {
  const buf = await subtle.digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function deriveAesKey(pass, salt, usage) {
  const baseKey = await subtle.importKey("raw", new TextEncoder().encode(pass), { name: "PBKDF2" }, false, ["deriveKey"]);
  return subtle.deriveKey(
    { name: "PBKDF2", salt, iterations: 210_000, hash: "SHA-256" },
    baseKey,
    { name: "AES-GCM", length: 256 },
    false,
    usage,
  );
}

async function encryptCx2(plainText, pass) {
  const salt = globalThis.crypto.getRandomValues(new Uint8Array(16));
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(12));
  const key = await deriveAesKey(pass, salt, ["encrypt"]);
  const cipher = new Uint8Array(
    await subtle.encrypt({ name: "AES-GCM", iv, tagLength: 128 }, key, new TextEncoder().encode(plainText)),
  );
  const packed = new Uint8Array(16 + 12 + cipher.length);
  packed.set(salt, 0);
  packed.set(iv, 16);
  packed.set(cipher, 28);
  return "cx2:" + Buffer.from(packed).toString("base64");
}

async function decryptCx2(cipherText, pass) {
  const packed = Buffer.from(cipherText.slice(4), "base64");
  const salt = packed.subarray(0, 16);
  const iv = packed.subarray(16, 28);
  const encrypted = packed.subarray(28);
  const key = await deriveAesKey(pass, salt, ["decrypt"]);
  const plain = await subtle.decrypt({ name: "AES-GCM", iv, tagLength: 128 }, key, encrypted);
  return new TextDecoder().decode(plain);
}

async function jsonReq(baseUrl, pathname, method = "GET", body = null, bearer = "") {
  const headers = {};
  if (body !== null) headers["Content-Type"] = "application/json";
  if (bearer) headers.Authorization = `Bearer ${bearer}`;
  const res = await fetch(`${baseUrl}${pathname}`, {
    method,
    headers,
    body: body !== null ? JSON.stringify(body) : undefined,
  });
  return { status: res.status, data: await res.json() };
}

test("mode-2 zero-knowledge key envelope, password re-wrap, and recovery-key-only reset", async (t) => {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  t.after(() => server.close());
  const addr = server.address();
  const baseUrl = `http://127.0.0.1:${addr.port}`;

  const masterKey = crypto.randomBytes(32).toString("base64url");
  const recoveryKey = "ZZRK-ABCDE-FGHIJ-KLMNP-QRSTU-VWXYZ-23456-789AB-CDEFG";
  const pass1 = "InitialPass#2026";
  const pass2 = "ChangedPass#2026";
  const passRecovered = "RecoveredPass#2026";

  const passKek1 = await sha256Hex(`zz-local-pass-kek-v1:${pass1}`);
  const recWrap = await sha256Hex(`zz-rec-wrap-v1:${recoveryKey}`);
  const recAuth = await sha256Hex(`zz-rec-auth-v1:${recoveryKey}`);

  const wrappedByPassword = await encryptCx2(JSON.stringify({ v: 1, k: masterKey }), passKek1);
  const wrappedByRecovery = await encryptCx2(JSON.stringify({ v: 1, k: masterKey }), recWrap);

  // 1. Setup admin with keyBundle
  const setup = await jsonReq(baseUrl, "/api/v1/auth/setup-admin", "POST", {
    username: "owner1",
    password: pass1,
    keyBundle: {
      wrappedByPassword,
      wrappedByRecovery,
      recoveryAuthToken: recAuth,
    },
  });
  assert.equal(setup.status, 201);
  assert.equal(setup.data.user.hasKeyBundle, true);
  assert.ok(setup.data.keyBundle.wrappedByPassword.startsWith("cx2:"));
  // Ensure wrappedByRecovery is NEVER leaked in setup/login responses
  assert.equal(setup.data.keyBundle.wrappedByRecovery, undefined);

  // 2. Push encrypted ledger using masterKey
  const ledgerCipher = await encryptCx2(JSON.stringify({ entries: [{ id: "e1", amount: 88 }] }), masterKey);
  const putRes = await jsonReq(
    baseUrl,
    `/api/v1/vaults/${setup.data.user.defaultVaultId}`,
    "PUT",
    {
      format: "chaoxi.encrypted_backup.v2",
      updatedAt: new Date().toISOString(),
      clientDevice: "test",
      entryCount: 1,
      expectedVersion: null,
      cipherText: ledgerCipher,
    },
    setup.data.sessionToken,
  );
  assert.equal(putRes.status, 201);

  // 3. Password change MUST include re-wrapped keyBundle
  const badPwdChange = await jsonReq(
    baseUrl,
    "/api/v1/me/password",
    "POST",
    { oldPassword: pass1, newPassword: pass2 },
    setup.data.sessionToken,
  );
  assert.equal(badPwdChange.status, 400);

  const passKek2 = await sha256Hex(`zz-local-pass-kek-v1:${pass2}`);
  const wrappedByPassword2 = await encryptCx2(JSON.stringify({ v: 1, k: masterKey }), passKek2);
  const goodPwdChange = await jsonReq(
    baseUrl,
    "/api/v1/me/password",
    "POST",
    { oldPassword: pass1, newPassword: pass2, wrappedByPassword: wrappedByPassword2 },
    setup.data.sessionToken,
  );
  assert.equal(goodPwdChange.status, 200);

  // 4. Recovery rate limit after 5 wrong tokens (use different user to not pollute owner1 bucket or use owner1 with wrong token)
  const wrongAuth = await sha256Hex("zz-rec-auth-v1:ZZRK-WRONG-WRONG-WRONG-WRONG-WRONG-WRONG-WRONG-WRONG");
  for (let i = 0; i < 5; i++) {
    const r = await jsonReq(baseUrl, "/api/v1/auth/recovery/fetch", "POST", {
      username: "owner1",
      recoveryAuthToken: wrongAuth,
    });
    assert.equal(r.status, 401);
  }
  const lockedRec = await jsonReq(baseUrl, "/api/v1/auth/recovery/fetch", "POST", {
    username: "owner1",
    recoveryAuthToken: recAuth,
  });
  assert.equal(lockedRec.status, 429);

  // Also test genuine recovery flow on a second user before lockout
  const reg = await jsonReq(baseUrl, "/api/v1/auth/register", "POST", {
    username: "alice",
    password: pass1,
    keyBundle: { wrappedByPassword, wrappedByRecovery, recoveryAuthToken: recAuth },
  });
  assert.equal(reg.status, 201);
  const aliceToken = reg.data.sessionToken;

  const aliceCipher = await encryptCx2(JSON.stringify({ entries: [{ id: "a1", amount: 666 }] }), masterKey);
  await jsonReq(
    baseUrl,
    `/api/v1/vaults/${reg.data.user.defaultVaultId}`,
    "PUT",
    {
      format: "chaoxi.encrypted_backup.v2",
      updatedAt: new Date().toISOString(),
      clientDevice: "test",
      entryCount: 1,
      expectedVersion: null,
      cipherText: aliceCipher,
    },
    aliceToken,
  );

  // 5. Forgot password -> fetch recovery bundle, unwrap masterKey, re-wrap with passRecovered, complete reset
  const fetchRec = await jsonReq(baseUrl, "/api/v1/auth/recovery/fetch", "POST", {
    username: "alice",
    recoveryAuthToken: recAuth,
  });
  assert.equal(fetchRec.status, 200);
  const unwrappedObj = JSON.parse(await decryptCx2(fetchRec.data.wrappedByRecovery, recWrap));
  assert.equal(unwrappedObj.k, masterKey);

  const recoveredKek = await sha256Hex(`zz-local-pass-kek-v1:${passRecovered}`);
  const wrappedByRecovered = await encryptCx2(JSON.stringify({ v: 1, k: unwrappedObj.k }), recoveredKek);
  const completeRec = await jsonReq(baseUrl, "/api/v1/auth/recovery/complete", "POST", {
    recoveryTicket: fetchRec.data.recoveryTicket,
    newPassword: passRecovered,
    wrappedByPassword: wrappedByRecovered,
  });
  assert.equal(completeRec.status, 200);

  // Old session must be revoked after recovery password reset
  const oldMe = await jsonReq(baseUrl, "/api/v1/auth/me", "GET", null, aliceToken);
  assert.equal(oldMe.status, 401);

  // New password logs in, unwraps masterKey, and decrypts original ledger!
  const relogin = await jsonReq(baseUrl, "/api/v1/auth/login", "POST", {
    username: "alice",
    password: passRecovered,
  });
  assert.equal(relogin.status, 200);
  const recoveredMasterObj = JSON.parse(await decryptCx2(relogin.data.keyBundle.wrappedByPassword, recoveredKek));
  assert.equal(recoveredMasterObj.k, masterKey);

  const vaultGet = await jsonReq(
    baseUrl,
    `/api/v1/vaults/${reg.data.user.defaultVaultId}`,
    "GET",
    null,
    relogin.data.sessionToken,
  );
  assert.equal(vaultGet.status, 200);
  const decryptedLedger = JSON.parse(await decryptCx2(vaultGet.data.cipherText, recoveredMasterObj.k));
  assert.equal(decryptedLedger.entries[0].amount, 666);
});

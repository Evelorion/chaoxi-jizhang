import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";

const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "zhizhang-auth-test-"));
process.env.DATA_DIR = tmpDir;
process.env.PORT = "0";

const { server, db } = await import("../dist/index.js");

let baseUrl = "";

test.before(async () => {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const addr = server.address();
  baseUrl = `http://127.0.0.1:${addr.port}`;
});

test.after(async () => {
  await new Promise((resolve) => server.close(resolve));
  db.close();
  fs.rmSync(tmpDir, { recursive: true, force: true });
});

test("admin & normal user roles, zero-knowledge isolation, and auto-discovery", async () => {
  // 1. Mobile pushes an unowned vault BEFORE accounts are set up
  const mobileCipher = "cx2:" + "M".repeat(96);
  const mobileRes = await fetch(`${baseUrl}/api/v1/vaults/phone-ledger`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer phone-sync-secret",
    },
    body: JSON.stringify({ cipherText: mobileCipher, entryCount: 8, clientDevice: "Android" }),
  });
  assert.equal(mobileRes.status, 201);

  // 2. Bootstrap check + setup admin
  const boot1 = await (await fetch(`${baseUrl}/api/v1/auth/bootstrap`)).json();
  assert.equal(boot1.initialized, false);

  const setupRes = await fetch(`${baseUrl}/api/v1/auth/setup-admin`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: "rootadmin", displayName: "主管理员", password: "admin-pass-123" }),
  });
  assert.equal(setupRes.status, 201);
  const setupBody = await setupRes.json();
  assert.equal(setupBody.user.role, "admin");
  assert.ok(setupBody.sessionToken.startsWith("zzs_"));
  // Admin auto-discovers unowned mobile vault without touching E2EE passphrase
  assert.ok(setupBody.vaults.some((v) => v.vaultId === "phone-ledger"));

  // Second setup-admin must be rejected
  const setup2 = await fetch(`${baseUrl}/api/v1/auth/setup-admin`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: "hacker", password: "password123" }),
  });
  assert.equal(setup2.status, 409);

  // 3. Normal user registers & creates their own private vault
  const regRes = await fetch(`${baseUrl}/api/v1/auth/register`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: "alice", displayName: "Alice", password: "alice-pass-123" }),
  });
  assert.equal(regRes.status, 201);
  const aliceAuth = await regRes.json();
  assert.equal(aliceAuth.user.role, "user");

  const aliceCipher = "cx2:" + "U".repeat(96);
  const alicePut = await fetch(`${baseUrl}/api/v1/vaults/${aliceAuth.user.defaultVaultId}`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${aliceAuth.sessionToken}`,
    },
    body: JSON.stringify({ cipherText: aliceCipher, entryCount: 4 }),
  });
  assert.equal(alicePut.status, 201);

  // Normal user cannot access admin routes
  const aliceAdminTry = await fetch(`${baseUrl}/api/v1/admin/overview`, {
    headers: { Authorization: `Bearer ${aliceAuth.sessionToken}` },
  });
  assert.equal(aliceAdminTry.status, 403);

  // 4. Zero-knowledge boundary: Admin can see metadata in /admin/vaults,
  //    CAN manage own vault, and CANNOT pull Alice's private ciphertext via /vaults/:id
  const adminVaultsRes = await fetch(`${baseUrl}/api/v1/admin/vaults`, {
    headers: { Authorization: `Bearer ${setupBody.sessionToken}` },
  });
  assert.equal(adminVaultsRes.status, 200);
  const adminVaults = await adminVaultsRes.json();
  assert.ok(adminVaults.vaults.some((v) => v.vaultId === aliceAuth.user.defaultVaultId && v.ownerUsername === "alice"));
  assert.equal("cipherText" in adminVaults.vaults[0], false);

  const adminPullAlice = await fetch(`${baseUrl}/api/v1/vaults/${aliceAuth.user.defaultVaultId}`, {
    headers: { Authorization: `Bearer ${setupBody.sessionToken}` },
  });
  assert.equal(adminPullAlice.status, 403);

  // Admin can use normal ledger features on their own vault
  const adminPullOwn = await fetch(`${baseUrl}/api/v1/vaults/phone-ledger`, {
    headers: { Authorization: `Bearer ${setupBody.sessionToken}` },
  });
  assert.equal(adminPullOwn.status, 200);
  assert.equal((await adminPullOwn.json()).cipherText, mobileCipher);

  // 5. Admin disables Alice -> Alice session immediately blocked
  const patchRes = await fetch(`${baseUrl}/api/v1/admin/users/${aliceAuth.user.id}`, {
    method: "PATCH",
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${setupBody.sessionToken}`,
    },
    body: JSON.stringify({ disabled: true }),
  });
  assert.equal(patchRes.status, 200);

  const aliceAfterDisable = await fetch(`${baseUrl}/api/v1/auth/me`, {
    headers: { Authorization: `Bearer ${aliceAuth.sessionToken}` },
  });
  assert.equal(aliceAfterDisable.status, 401);
});

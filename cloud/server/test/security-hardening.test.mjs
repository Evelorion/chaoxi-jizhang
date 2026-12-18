import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";

const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "zhizhang-harden-test-"));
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

test("security headers, login brute-force lockout, and active session revocation", async () => {
  const healthRes = await fetch(`${baseUrl}/api/v1/health`);
  assert.equal(healthRes.headers.get("x-content-type-options"), "nosniff");
  assert.equal(healthRes.headers.get("x-frame-options"), "DENY");
  assert.equal(healthRes.headers.get("referrer-policy"), "no-referrer");
  assert.ok((healthRes.headers.get("content-security-policy") || "").includes("frame-ancestors 'none'"));

  // Setup user and create two distinct sessions
  const setupRes = await fetch(`${baseUrl}/api/v1/auth/setup-admin`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: "guardadmin", password: "correct-password-1" }),
  });
  assert.equal(setupRes.status, 201);
  const { sessionToken: token1 } = await setupRes.json();

  const login2Res = await fetch(`${baseUrl}/api/v1/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json", "User-Agent": "TestBrowser/2.0" },
    body: JSON.stringify({ username: "guardadmin", password: "correct-password-1" }),
  });
  assert.equal(login2Res.status, 200);
  const { sessionToken: token2 } = await login2Res.json();

  const sessionsBefore = await (
    await fetch(`${baseUrl}/api/v1/me/sessions`, { headers: { Authorization: `Bearer ${token2}` } })
  ).json();
  assert.equal(sessionsBefore.sessions.length, 2);
  assert.equal(sessionsBefore.sessions.filter((s) => s.isCurrent).length, 1);

  // Revoke all other sessions from token2 -> token1 must become 401
  const revokeRes = await fetch(`${baseUrl}/api/v1/me/sessions/revoke-others`, {
    method: "POST",
    headers: { Authorization: `Bearer ${token2}` },
  });
  assert.equal(revokeRes.status, 200);

  const token1After = await fetch(`${baseUrl}/api/v1/auth/me`, {
    headers: { Authorization: `Bearer ${token1}` },
  });
  assert.equal(token1After.status, 401);

  const token2After = await fetch(`${baseUrl}/api/v1/auth/me`, {
    headers: { Authorization: `Bearer ${token2}` },
  });
  assert.equal(token2After.status, 200);

  // 5 consecutive failed logins trigger 429 cooldown (even if X-Forwarded-For is spoofed!)
  for (let i = 0; i < 5; i++) {
    const failRes = await fetch(`${baseUrl}/api/v1/auth/login`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Forwarded-For": `203.0.113.${10 + i}`,
      },
      body: JSON.stringify({ username: "guardadmin", password: "wrong-password" }),
    });
    assert.equal(failRes.status, 401);
  }
  const lockedRes = await fetch(`${baseUrl}/api/v1/auth/login`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Forwarded-For": "198.51.100.99",
    },
    body: JSON.stringify({ username: "guardadmin", password: "correct-password-1" }),
  });
  assert.equal(lockedRes.status, 429);

  // Short sync token (< 8 chars) rejected when creating unowned vault
  const weakVaultRes = await fetch(`${baseUrl}/api/v1/vaults/weak-token-vault`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer 1234",
    },
    body: JSON.stringify({ cipherText: "cx2:" + "Z".repeat(64) }),
  });
  assert.equal(weakVaultRes.status, 400);
});

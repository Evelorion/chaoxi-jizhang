import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";

const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "zhizhang-server-test-"));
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

test("health endpoint works", async () => {
  const res = await fetch(`${baseUrl}/api/v1/health`);
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.protocol, "cx2-e2ee");
});

test("PUT/GET/403/409/history flow stores only cx2 ciphertext", async () => {
  const fakeCipher1 = "cx2:" + "A".repeat(80);
  const res1 = await fetch(`${baseUrl}/api/v1/vaults/my_test_vault`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer secret-sync-token",
    },
    body: JSON.stringify({
      cipherText: fakeCipher1,
      entryCount: 12,
      clientDevice: "unit-test",
    }),
  });
  assert.equal(res1.status, 201);
  const created = await res1.json();
  assert.equal(created.version, 1);
  assert.equal(created.cipherText, fakeCipher1);

  const wrongAuth = await fetch(`${baseUrl}/api/v1/vaults/my_test_vault`, {
    headers: { Authorization: "Bearer wrong-token" },
  });
  assert.equal(wrongAuth.status, 403);

  const conflict = await fetch(`${baseUrl}/api/v1/vaults/my_test_vault`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer secret-sync-token",
    },
    body: JSON.stringify({
      cipherText: "cx2:" + "B".repeat(80),
      expectedVersion: 0,
    }),
  });
  assert.equal(conflict.status, 409);

  const fakeCipher2 = "cx2:" + "C".repeat(80);
  const res2 = await fetch(`${baseUrl}/api/v1/vaults/my_test_vault`, {
    method: "PUT",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer secret-sync-token",
    },
    body: JSON.stringify({
      cipherText: fakeCipher2,
      expectedVersion: 1,
      entryCount: 15,
    }),
  });
  assert.equal(res2.status, 200);
  const updated = await res2.json();
  assert.equal(updated.version, 2);

  const histRes = await fetch(`${baseUrl}/api/v1/vaults/my_test_vault/history`, {
    headers: { Authorization: "Bearer secret-sync-token" },
  });
  assert.equal(histRes.status, 200);
  const hist = await histRes.json();
  assert.equal(hist.snapshots.length, 2);
});

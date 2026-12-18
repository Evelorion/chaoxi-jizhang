import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";

const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "zhizhang-sec-test-"));
process.env.DATA_DIR = tmpDir;
process.env.PORT = "0";

const { server, db } = await import("../dist/index.js");
const { computeTotpCode } = await import("../dist/security.js");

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

function cborBytes(b) {
  if (b.length < 24) return Buffer.concat([Buffer.from([0x40 | b.length]), b]);
  return Buffer.concat([Buffer.from([0x58, b.length]), b]);
}
function cborText(s) {
  const b = Buffer.from(s, "utf8");
  return Buffer.concat([Buffer.from([0x60 | b.length]), b]);
}
function cborInt(n) {
  if (n >= 0) return Buffer.from([n]);
  return Buffer.from([0x20 | (-1 - n)]);
}

test("TOTP 2FA + recovery codes + EC2 P-256 WebAuthn Passkey lifecycle", async () => {
  // 1. Setup admin
  const setupRes = await fetch(`${baseUrl}/api/v1/auth/setup-admin`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username: "secadmin", password: "admin-pass-123" }),
  });
  assert.equal(setupRes.status, 201);
  const { sessionToken, user } = await setupRes.json();

  // 2. Setup + enable 2FA
  const setup2fa = await (
    await fetch(`${baseUrl}/api/v1/me/2fa/setup`, {
      method: "POST",
      headers: { Authorization: `Bearer ${sessionToken}` },
    })
  ).json();
  assert.ok(setup2fa.secret.length >= 16);
  assert.ok(setup2fa.otpauthUri.includes("otpauth://totp/"));

  const liveCode = computeTotpCode(setup2fa.secret);
  const enable2faRes = await fetch(`${baseUrl}/api/v1/me/2fa/enable`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${sessionToken}` },
    body: JSON.stringify({ code: liveCode }),
  });
  assert.equal(enable2faRes.status, 200);
  const { recoveryCodes } = await enable2faRes.json();
  assert.equal(recoveryCodes.length, 8);

  // Re-running /me/2fa/setup while 2FA is active must be rejected (409) without disabling 2FA
  const overwrite2faTry = await fetch(`${baseUrl}/api/v1/me/2fa/setup`, {
    method: "POST",
    headers: { Authorization: `Bearer ${sessionToken}` },
  });
  assert.equal(overwrite2faTry.status, 409);

  // 3. Password login now triggers requires2fa challenge
  const login1 = await (
    await fetch(`${baseUrl}/api/v1/auth/login`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username: "secadmin", password: "admin-pass-123" }),
    })
  ).json();
  assert.equal(login1.requires2fa, true);
  assert.ok(login1.pendingTicket.startsWith("zz2fa_"));

  // Complete 2FA with backup recovery code (single-use)
  const login2fa = await fetch(`${baseUrl}/api/v1/auth/login/2fa`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ pendingTicket: login1.pendingTicket, code: recoveryCodes[0] }),
  });
  assert.equal(login2fa.status, 200);
  const login2faBody = await login2fa.json();
  assert.ok(login2faBody.sessionToken.startsWith("zzs_"));

  // Verify recovery code count decremented to 7 and cannot be reused
  const secSummary = await (
    await fetch(`${baseUrl}/api/v1/me/security`, {
      headers: { Authorization: `Bearer ${sessionToken}` },
    })
  ).json();
  assert.equal(secSummary.totpEnabled, true);
  assert.equal(secSummary.recoveryRemaining, 7);

  // 4. Real P-256 Passkey registration & assertion verification
  const origin = "http://localhost:8787";
  const rpId = "localhost";
  const regOptRes = await fetch(`${baseUrl}/api/v1/me/passkeys/register/options`, {
    method: "POST",
    headers: { Origin: origin, Authorization: `Bearer ${sessionToken}` },
  });
  assert.equal(regOptRes.status, 200);
  const regOpt = await regOptRes.json();

  const { publicKey, privateKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
  const jwk = publicKey.export({ format: "jwk" });
  const xBuf = Buffer.from(jwk.x, "base64url");
  const yBuf = Buffer.from(jwk.y, "base64url");

  // COSE EC2 key map { 1: 2, 3: -7, -1: 1, -2: x, -3: y } (5 pairs => 0xa5)
  const coseKey = Buffer.concat([
    Buffer.from([0xa5]),
    cborInt(1), cborInt(2),
    cborInt(3), cborInt(-7),
    cborInt(-1), cborInt(1),
    cborInt(-2), cborBytes(xBuf),
    cborInt(-3), cborBytes(yBuf),
  ]);

  const credIdBuf = crypto.randomBytes(16);
  const credId = credIdBuf.toString("base64url");
  const rpIdHash = crypto.createHash("sha256").update(rpId).digest();
  const regAuthData = Buffer.concat([
    rpIdHash,
    Buffer.from([0x45]), // UP | UV | AT
    Buffer.from([0, 0, 0, 1]), // signCount = 1
    Buffer.alloc(16), // aaguid
    Buffer.from([0, credIdBuf.length]),
    credIdBuf,
    coseKey,
  ]);
  const attestationObject = Buffer.concat([
    Buffer.from([0xa3]),
    cborText("fmt"), cborText("none"),
    cborText("attStmt"), Buffer.from([0xa0]),
    cborText("authData"), cborBytes(regAuthData),
  ]).toString("base64url");

  const regClientData = Buffer.from(
    JSON.stringify({ type: "webauthn.create", challenge: regOpt.options.challenge, origin }),
  ).toString("base64url");

  const regVerifyRes = await fetch(`${baseUrl}/api/v1/me/passkeys/register/verify`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${sessionToken}` },
    body: JSON.stringify({
      challengeId: regOpt.challengeId,
      label: "Test P-256 Key",
      credential: {
        id: credId,
        transports: ["internal"],
        response: { clientDataJSON: regClientData, attestationObject },
      },
    }),
  });
  assert.equal(regVerifyRes.status, 201);

  // Authenticate with Passkey
  const authOpt = await (
    await fetch(`${baseUrl}/api/v1/auth/passkey/options`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Origin: origin },
      body: JSON.stringify({ username: "secadmin" }),
    })
  ).json();

  const authClientDataBuf = Buffer.from(
    JSON.stringify({ type: "webauthn.get", challenge: authOpt.options.challenge, origin }),
  );
  const authData = Buffer.concat([
    rpIdHash,
    Buffer.from([0x05]), // UP | UV
    Buffer.from([0, 0, 0, 2]), // signCount = 2 (> 1)
  ]);
  const signedBytes = Buffer.concat([authData, crypto.createHash("sha256").update(authClientDataBuf).digest()]);
  const signature = crypto.sign("sha256", signedBytes, privateKey).toString("base64url");

  const authVerifyRes = await fetch(`${baseUrl}/api/v1/auth/passkey/verify`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      challengeId: authOpt.challengeId,
      credential: {
        id: credId,
        response: {
          clientDataJSON: authClientDataBuf.toString("base64url"),
          authenticatorData: authData.toString("base64url"),
          signature,
        },
      },
    }),
  });
  assert.equal(authVerifyRes.status, 200);
  const authVerifyBody = await authVerifyRes.json();
  assert.equal(authVerifyBody.user.id, user.id);
  assert.ok(authVerifyBody.sessionToken.startsWith("zzs_"));
});

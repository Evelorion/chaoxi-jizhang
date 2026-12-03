import crypto from "node:crypto";

const BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

export function toBase64Url(buf: Buffer | Uint8Array): string {
  return Buffer.from(buf).toString("base64url");
}

export function fromBase64Url(input: string): Buffer {
  return Buffer.from(input, "base64url");
}

export function generateTotpSecret(numBytes = 20): string {
  const bytes = crypto.randomBytes(numBytes);
  let bits = 0;
  let value = 0;
  let out = "";
  for (const b of bytes) {
    value = (value << 8) | b;
    bits += 8;
    while (bits >= 5) {
      out += BASE32_ALPHABET[(value >>> (bits - 5)) & 31];
      bits -= 5;
    }
  }
  if (bits > 0) {
    out += BASE32_ALPHABET[(value << (5 - bits)) & 31];
  }
  return out;
}

export function decodeBase32(raw: string): Buffer {
  const clean = raw.toUpperCase().replace(/[\s=-]+/g, "");
  let bits = 0;
  let value = 0;
  const out: number[] = [];
  for (const ch of clean) {
    const idx = BASE32_ALPHABET.indexOf(ch);
    if (idx < 0) throw new Error("Invalid Base32 character");
    value = (value << 5) | idx;
    bits += 5;
    if (bits >= 8) {
      out.push((value >>> (bits - 8)) & 0xff);
      bits -= 8;
    }
  }
  return Buffer.from(out);
}

export function computeTotpCode(secretBase32: string, timestampMs = Date.now(), stepSec = 30): string {
  const key = decodeBase32(secretBase32);
  const counter = BigInt(Math.floor(timestampMs / 1000 / stepSec));
  const msg = Buffer.alloc(8);
  msg.writeBigUInt64BE(counter, 0);
  const hmac = crypto.createHmac("sha1", key).update(msg).digest();
  const offset = hmac[hmac.length - 1] & 0x0f;
  const binary =
    ((hmac[offset] & 0x7f) << 24) |
    ((hmac[offset + 1] & 0xff) << 16) |
    ((hmac[offset + 2] & 0xff) << 8) |
    (hmac[offset + 3] & 0xff);
  return String(binary % 1_000_000).padStart(6, "0");
}

export function verifyTotpCode(secretBase32: string, code: string, window = 1, timestampMs = Date.now()): boolean {
  const normalized = code.trim().replace(/\s+/g, "");
  if (!/^\d{6}$/.test(normalized)) return false;
  const expectedBuf = Buffer.from(normalized, "utf8");
  for (let delta = -window; delta <= window; delta++) {
    const candidate = computeTotpCode(secretBase32, timestampMs + delta * 30_000);
    const candBuf = Buffer.from(candidate, "utf8");
    if (candBuf.length === expectedBuf.length && crypto.timingSafeEqual(candBuf, expectedBuf)) {
      return true;
    }
  }
  return false;
}

export function buildOtpAuthUri(username: string, secretBase32: string, issuer = "ZhiZhang"): string {
  const label = encodeURIComponent(`${issuer}:${username}`);
  return `otpauth://totp/${label}?secret=${encodeURIComponent(secretBase32)}&issuer=${encodeURIComponent(issuer)}&algorithm=SHA1&digits=6&period=30`;
}

export function generateRecoveryCodes(count = 8): string[] {
  const out: string[] = [];
  for (let i = 0; i < count; i++) {
    const hex = crypto.randomBytes(4).toString("hex").toUpperCase();
    out.push(`${hex.slice(0, 4)}-${hex.slice(4, 8)}`);
  }
  return out;
}

// ── Minimal Deterministic CBOR Decoder (for WebAuthn attestationObject & COSE keys) ──
type CborValue = unknown;

function decodeCborItem(buf: Buffer, state: { offset: number }): CborValue {
  if (state.offset >= buf.length) throw new Error("Unexpected end of CBOR input");
  const initial = buf[state.offset++];
  const major = initial >>> 5;
  const info = initial & 0x1f;

  const readUint = (ai: number): number => {
    if (ai < 24) return ai;
    if (ai === 24) {
      const v = buf.readUInt8(state.offset);
      state.offset += 1;
      return v;
    }
    if (ai === 25) {
      const v = buf.readUInt16BE(state.offset);
      state.offset += 2;
      return v;
    }
    if (ai === 26) {
      const v = buf.readUInt32BE(state.offset);
      state.offset += 4;
      return v;
    }
    throw new Error(`Unsupported CBOR length info: ${ai}`);
  };

  if (major === 0) return readUint(info);
  if (major === 1) return -1 - readUint(info);
  if (major === 2) {
    const len = readUint(info);
    const slice = buf.subarray(state.offset, state.offset + len);
    if (slice.length !== len) throw new Error("Truncated CBOR byte string");
    state.offset += len;
    return Buffer.from(slice);
  }
  if (major === 3) {
    const len = readUint(info);
    const slice = buf.subarray(state.offset, state.offset + len);
    if (slice.length !== len) throw new Error("Truncated CBOR text string");
    state.offset += len;
    return slice.toString("utf8");
  }
  if (major === 4) {
    const len = readUint(info);
    const arr: CborValue[] = [];
    for (let i = 0; i < len; i++) arr.push(decodeCborItem(buf, state));
    return arr;
  }
  if (major === 5) {
    const len = readUint(info);
    const map = new Map<unknown, unknown>();
    for (let i = 0; i < len; i++) {
      const k = decodeCborItem(buf, state);
      const v = decodeCborItem(buf, state);
      map.set(k, v);
    }
    return map;
  }
  if (major === 7) {
    if (info === 20) return false;
    if (info === 21) return true;
    if (info === 22) return null;
    if (info === 23) return undefined;
  }
  throw new Error(`Unsupported CBOR major type: ${major}`);
}

export function decodeCbor(buf: Buffer): CborValue {
  return decodeCborItem(buf, { offset: 0 });
}

function coseKeyToSpkiPem(coseMap: Map<unknown, unknown>): { pem: string; alg: number } {
  const kty = coseMap.get(1);
  const alg = coseMap.get(3);
  if (typeof alg !== "number") throw new Error("Missing COSE algorithm");

  // EC2 P-256 (ES256 = -7)
  if (kty === 2 && alg === -7) {
    const crv = coseMap.get(-1);
    const x = coseMap.get(-2);
    const y = coseMap.get(-3);
    if (crv !== 1 || !Buffer.isBuffer(x) || !Buffer.isBuffer(y)) {
      throw new Error("Invalid ES256 P-256 COSE key");
    }
    const pub = crypto.createPublicKey({
      key: { kty: "EC", crv: "P-256", x: toBase64Url(x), y: toBase64Url(y) },
      format: "jwk",
    });
    return { pem: pub.export({ type: "spki", format: "pem" }).toString(), alg };
  }

  // RSA (RS256 = -257)
  if (kty === 3 && alg === -257) {
    const n = coseMap.get(-1);
    const e = coseMap.get(-2);
    if (!Buffer.isBuffer(n) || !Buffer.isBuffer(e)) {
      throw new Error("Invalid RS256 COSE key");
    }
    const pub = crypto.createPublicKey({
      key: { kty: "RSA", n: toBase64Url(n), e: toBase64Url(e) },
      format: "jwk",
    });
    return { pem: pub.export({ type: "spki", format: "pem" }).toString(), alg };
  }

  throw new Error(`Unsupported Passkey COSE algorithm (kty=${String(kty)}, alg=${alg})`);
}

function validateClientData(
  clientDataB64u: string,
  expectedType: "webauthn.create" | "webauthn.get",
  expectedChallenge: string,
  expectedOrigin: string,
): Buffer {
  const buf = fromBase64Url(clientDataB64u);
  const parsed = JSON.parse(buf.toString("utf8")) as {
    type?: string;
    challenge?: string;
    origin?: string;
  };
  if (parsed.type !== expectedType) {
    throw new Error(`Invalid WebAuthn clientData type: ${parsed.type}`);
  }
  if (parsed.challenge !== expectedChallenge) {
    throw new Error("WebAuthn challenge mismatch");
  }
  if (parsed.origin !== expectedOrigin) {
    throw new Error(`WebAuthn origin mismatch: ${parsed.origin} != ${expectedOrigin}`);
  }
  return buf;
}

export function verifyWebAuthnRegistration(params: {
  credentialId: string;
  clientDataJSON: string;
  attestationObject: string;
  expectedChallenge: string;
  expectedOrigin: string;
  expectedRpId: string;
}): { credentialId: string; publicKeySpkiPem: string; alg: number; signCount: number } {
  validateClientData(params.clientDataJSON, "webauthn.create", params.expectedChallenge, params.expectedOrigin);

  const attObj = decodeCbor(fromBase64Url(params.attestationObject));
  if (!(attObj instanceof Map)) throw new Error("Invalid attestationObject CBOR");
  const authData = attObj.get("authData");
  if (!Buffer.isBuffer(authData) || authData.length < 55) {
    throw new Error("Invalid WebAuthn authenticatorData");
  }

  const rpIdHash = authData.subarray(0, 32);
  const expectedRpHash = crypto.createHash("sha256").update(params.expectedRpId).digest();
  if (!crypto.timingSafeEqual(rpIdHash, expectedRpHash)) {
    throw new Error("WebAuthn RP ID hash mismatch");
  }

  const flags = authData[32];
  if ((flags & 0x01) === 0) throw new Error("User presence flag missing");
  if ((flags & 0x40) === 0) throw new Error("Attested credential data flag missing");

  const signCount = authData.readUInt32BE(33);
  const credIdLen = authData.readUInt16BE(53);
  const credEnd = 55 + credIdLen;
  if (authData.length <= credEnd) throw new Error("Truncated attested credential data");

  const credIdBuf = authData.subarray(55, credEnd);
  const extractedCredId = toBase64Url(credIdBuf);
  if (params.credentialId && extractedCredId !== params.credentialId) {
    throw new Error("Credential ID mismatch");
  }

  const coseMap = decodeCbor(authData.subarray(credEnd));
  if (!(coseMap instanceof Map)) throw new Error("Invalid COSE public key CBOR");
  const { pem, alg } = coseKeyToSpkiPem(coseMap);

  return {
    credentialId: extractedCredId,
    publicKeySpkiPem: pem,
    alg,
    signCount,
  };
}

export function verifyWebAuthnAssertion(params: {
  clientDataJSON: string;
  authenticatorData: string;
  signature: string;
  expectedChallenge: string;
  expectedOrigin: string;
  expectedRpId: string;
  storedPublicKeyPem: string;
  storedSignCount: number;
}): { newSignCount: number } {
  const clientDataBuf = validateClientData(
    params.clientDataJSON,
    "webauthn.get",
    params.expectedChallenge,
    params.expectedOrigin,
  );
  const authData = fromBase64Url(params.authenticatorData);
  if (authData.length < 37) throw new Error("Invalid authenticatorData length");

  const rpIdHash = authData.subarray(0, 32);
  const expectedRpHash = crypto.createHash("sha256").update(params.expectedRpId).digest();
  if (!crypto.timingSafeEqual(rpIdHash, expectedRpHash)) {
    throw new Error("WebAuthn RP ID hash mismatch");
  }

  const flags = authData[32];
  if ((flags & 0x01) === 0) throw new Error("User presence flag missing");

  const newSignCount = authData.readUInt32BE(33);
  if (params.storedSignCount > 0 && newSignCount > 0 && newSignCount <= params.storedSignCount) {
    throw new Error("Passkey signCount did not advance (possible cloned authenticator)");
  }

  const clientHash = crypto.createHash("sha256").update(clientDataBuf).digest();
  const signedPayload = Buffer.concat([authData, clientHash]);
  const signatureBuf = fromBase64Url(params.signature);

  const ok = crypto.verify("sha256", signedPayload, params.storedPublicKeyPem, signatureBuf);
  if (!ok) throw new Error("Invalid Passkey signature");

  return { newSignCount };
}

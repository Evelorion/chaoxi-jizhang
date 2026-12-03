export function isPasskeySupported(): boolean {
  return Boolean(typeof window !== "undefined" && window.PublicKeyCredential && navigator.credentials);
}

export function bufferToBase64Url(buf: ArrayBuffer | Uint8Array): string {
  const bytes = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
  let binary = "";
  for (let i = 0; i < bytes.byteLength; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

export function base64UrlToBuffer(b64u: string): ArrayBuffer {
  const padded = b64u.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((b64u.length + 3) % 4);
  const bin = atob(padded);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out.buffer;
}

export async function createBrowserPasskey(options: {
  challenge: string;
  rp: { id: string; name: string };
  user: { id: string; name: string; displayName: string };
  pubKeyCredParams: Array<{ type: "public-key"; alg: number }>;
  excludeCredentials?: Array<{ type: "public-key"; id: string; transports?: string[] }>;
  authenticatorSelection?: AuthenticatorSelectionCriteria;
  timeout?: number;
  attestation?: AttestationConveyancePreference;
}) {
  const cred = (await navigator.credentials.create({
    publicKey: {
      challenge: base64UrlToBuffer(options.challenge),
      rp: options.rp,
      user: {
        id: base64UrlToBuffer(options.user.id),
        name: options.user.name,
        displayName: options.user.displayName,
      },
      pubKeyCredParams: options.pubKeyCredParams,
      excludeCredentials: (options.excludeCredentials || []).map((c) => ({
        type: "public-key",
        id: base64UrlToBuffer(c.id),
        transports: c.transports as AuthenticatorTransport[] | undefined,
      })),
      authenticatorSelection: options.authenticatorSelection,
      timeout: options.timeout ?? 60000,
      attestation: options.attestation ?? "none",
    },
  })) as PublicKeyCredential | null;

  if (!cred) throw new Error("未完成 Passkey 创建");
  const resp = cred.response as AuthenticatorAttestationResponse;
  return {
    id: cred.id,
    transports: typeof resp.getTransports === "function" ? resp.getTransports() : [],
    response: {
      clientDataJSON: bufferToBase64Url(resp.clientDataJSON),
      attestationObject: bufferToBase64Url(resp.attestationObject),
    },
  };
}

export async function getBrowserPasskeyAssertion(options: {
  challenge: string;
  rpId: string;
  allowCredentials?: Array<{ type: "public-key"; id: string; transports?: string[] }>;
  userVerification?: UserVerificationRequirement;
  timeout?: number;
}) {
  const cred = (await navigator.credentials.get({
    publicKey: {
      challenge: base64UrlToBuffer(options.challenge),
      rpId: options.rpId,
      allowCredentials: (options.allowCredentials || []).map((c) => ({
        type: "public-key",
        id: base64UrlToBuffer(c.id),
        transports: c.transports as AuthenticatorTransport[] | undefined,
      })),
      userVerification: options.userVerification ?? "preferred",
      timeout: options.timeout ?? 60000,
    },
  })) as PublicKeyCredential | null;

  if (!cred) throw new Error("未选择 Passkey 或验证已取消");
  const resp = cred.response as AuthenticatorAssertionResponse;
  return {
    id: cred.id,
    response: {
      clientDataJSON: bufferToBase64Url(resp.clientDataJSON),
      authenticatorData: bufferToBase64Url(resp.authenticatorData),
      signature: bufferToBase64Url(resp.signature),
    },
  };
}

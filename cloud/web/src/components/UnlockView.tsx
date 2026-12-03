import React, { useEffect, useState } from "react";
import {
  ArrowRight,
  Check,
  Cloud,
  Copy,
  Crown,
  Download,
  FileUp,
  Fingerprint,
  KeyRound,
  Lock,
  PlusCircle,
  RotateCcw,
  ShieldCheck,
  Smartphone,
  Sparkles,
  UserPlus,
  Users,
} from "lucide-react";
import type { LedgerBook } from "../types/ledger";
import { createEmptyBook } from "../types/ledger";
import {
  beginPasskeyLogin,
  checkServerHealth,
  completeRecoveryPasswordReset,
  fetchAuthBootstrap,
  fetchRecoveryKeyBundle,
  finishPasskeyLogin,
  loginAccount,
  pullCloudVault,
  pushCloudVault,
  registerAccount,
  setupAdminAccount,
  verify2faLogin,
  type AuthSessionPayload,
  type BootstrapStatus,
  type SyncConnection,
} from "../lib/syncApi";
import { getBrowserPasskeyAssertion, isPasskeySupported } from "../lib/webauthn";
import {
  createAccountKeyBundle,
  deriveRecoverySecrets,
  parseBackupFileJson,
  unwrapMasterKeyWithPassword,
  unwrapMasterKeyWithRecoveryKey,
  wrapMasterKeyWithPassword,
} from "../lib/vaultCipher";
import { t, type WebLang } from "../lib/i18n";

interface Props {
  lang: WebLang;
  onChangeLang: (lang: WebLang) => void;
  onUnlock: (book: LedgerBook, conn: SyncConnection | null, cloudVersion: number | null) => void;
}

export const UnlockView: React.FC<Props> = ({ lang, onChangeLang, onUnlock }) => {
  const [mode, setMode] = useState<"account" | "token" | "file">("account");
  const [serverUrl, setServerUrl] = useState(
    () => localStorage.getItem("zz_server_url") || window.location.origin,
  );
  const [bootstrap, setBootstrap] = useState<BootstrapStatus | null>(null);
  const [accountAction, setAccountAction] = useState<"login" | "register" | "setup-admin" | "recover">("login");

  // Account fields
  const [username, setUsername] = useState(() => localStorage.getItem("zz_username") || "");
  const [displayName, setDisplayName] = useState("");
  const [password, setPassword] = useState("");

  // Authenticated session awaiting key unwrap / vault unlock
  const [authedSession, setAuthedSession] = useState<AuthSessionPayload | null>(null);
  const [unlockSecretInput, setUnlockSecretInput] = useState("");
  const [useLegacyManualPass, setUseLegacyManualPass] = useState(false);

  // Mandatory recovery private key backup step right after registration/admin setup
  const [createdRecoveryBackup, setCreatedRecoveryBackup] = useState<{
    base: string;
    sessionData: AuthSessionPayload;
    masterKey: string;
    recoveryKey: string;
  } | null>(null);
  const [recoveryConfirmed, setRecoveryConfirmed] = useState(false);
  const [copiedRecovery, setCopiedRecovery] = useState(false);

  // Forgot-password private-key recovery fields
  const [recoveryKeyInput, setRecoveryKeyInput] = useState("");
  const [recoveryNewPassword, setRecoveryNewPassword] = useState("");

  const [pending2faTicket, setPending2faTicket] = useState<string | null>(null);
  const [totpCode, setTotpCode] = useState("");

  // Direct token / E2EE passphrase fields (Token / File tabs & legacy manual fallback)
  const [vaultId, setVaultId] = useState(() => localStorage.getItem("zz_vault_id") || "my-ledger");
  const [syncToken, setSyncToken] = useState("");
  const [passphrase, setPassphrase] = useState(() => sessionStorage.getItem("zz_e2ee_pass") || "");
  const [createNew, setCreateNew] = useState(false);

  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");
  const [pendingJson, setPendingJson] = useState<string | null>(null);
  const [offerCreateOnMissing, setOfferCreateOnMissing] = useState(false);

  const isLocalHost =
    window.location.hostname === "127.0.0.1" || window.location.hostname === "localhost";
  const hasWebCrypto = Boolean(globalThis.crypto?.subtle);

  useEffect(() => {
    let alive = true;
    fetchAuthBootstrap(serverUrl)
      .then((b) => {
        if (!alive) return;
        setBootstrap(b);
        if (!b.initialized) {
          setAccountAction("setup-admin");
        } else if (accountAction === "setup-admin") {
          setAccountAction("login");
        }
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [serverUrl]);

  const enterWorkspaceWithConn = async (conn: SyncConnection, shouldCreateIfMissing: boolean) => {
    localStorage.setItem("zz_server_url", conn.serverUrl);
    localStorage.setItem("zz_vault_id", conn.vaultId);
    if (conn.user) localStorage.setItem("zz_username", conn.user.username);
    if (conn.sessionToken) localStorage.setItem("zz_session_token", conn.sessionToken);
    if (conn.passphrase) sessionStorage.setItem("zz_e2ee_pass", conn.passphrase);

    try {
      const { record, book } = await pullCloudVault(conn);
      onUnlock(book, conn, record.version);
    } catch (err) {
      const msg = err instanceof Error ? err.message : "解密失败";
      if (shouldCreateIfMissing && (msg.includes("404") || msg.includes("not found"))) {
        const freshBook = createEmptyBook();
        freshBook.settings.cloudSyncEnabled = true;
        freshBook.settings.cloudServerUrl = conn.serverUrl;
        freshBook.settings.cloudVaultId = conn.vaultId;
        if (conn.user?.displayName) freshBook.settings.userName = conn.user.displayName;
        const pushed = await pushCloudVault(conn, freshBook, null);
        onUnlock(freshBook, conn, pushed.record?.version ?? 1);
        return;
      }
      throw err;
    }
  };

  const unlockWithAuthedSession = async (
    base: string,
    sessionData: AuthSessionPayload,
    isFreshAccount: boolean,
    resolvedKey: string,
  ) => {
    setAuthedSession(sessionData);
    setPassphrase(resolvedKey);
    const defaultId = sessionData.user.defaultVaultId;
    const hasDefaultOnCloud = sessionData.vaults.some((v) => v.vaultId === defaultId);
    const chosenVaultId = isFreshAccount
      ? defaultId
      : hasDefaultOnCloud
        ? defaultId
        : sessionData.vaults[0]?.vaultId || defaultId;
    setVaultId(chosenVaultId);

    const existsOnCloud = sessionData.vaults.some((v) => v.vaultId === chosenVaultId);
    const conn: SyncConnection = {
      serverUrl: base,
      vaultId: chosenVaultId,
      syncToken: "",
      passphrase: resolvedKey,
      sessionToken: sessionData.sessionToken,
      user: sessionData.user,
    };

    try {
      await enterWorkspaceWithConn(conn, !existsOnCloud);
    } catch (decryptErr) {
      if (chosenVaultId !== defaultId && !hasDefaultOnCloud) {
        setVaultId(defaultId);
        await enterWorkspaceWithConn({ ...conn, vaultId: defaultId }, true);
        return;
      }
      throw decryptErr;
    }
  };

  const resolveKeyFromLoginSecret = async (
    base: string,
    sessionData: AuthSessionPayload,
    secretInput: string,
  ): Promise<string> => {
    const trimmed = secretInput.trim();
    if (!trimmed) throw new Error("请输入账号登录密码或恢复私钥");
    if (useLegacyManualPass || !sessionData.keyBundle?.wrappedByPassword) {
      if (trimmed.length < 4) throw new Error("手工口令至少需要 4 位");
      return trimmed;
    }
    if (trimmed.toUpperCase().startsWith("ZZRK")) {
      const { authToken } = await deriveRecoverySecrets(trimmed);
      const { wrappedByRecovery } = await fetchRecoveryKeyBundle(base, sessionData.user.username, authToken);
      return unwrapMasterKeyWithRecoveryKey(wrappedByRecovery, trimmed);
    }
    return unwrapMasterKeyWithPassword(sessionData.keyBundle.wrappedByPassword, secretInput);
  };

  const handlePasskeySignIn = async () => {
    setError("");
    setStatus("");
    if (!isPasskeySupported()) {
      setError("当前浏览器不支持 WebAuthn Passkey");
      return;
    }
    if (window.location.hostname === "127.0.0.1") {
      setError("Passkey 需通过 http://localhost:8787 或 HTTPS 域名使用（浏览器不支持 127.0.0.1）");
      return;
    }
    setBusy(true);
    try {
      const base = serverUrl.trim() || window.location.origin;
      const { challengeId, options } = await beginPasskeyLogin(base, username.trim() || undefined);
      const assertion = await getBrowserPasskeyAssertion(options);
      const sessionData = await finishPasskeyLogin(base, challengeId, assertion);
      const cachedKey = sessionStorage.getItem("zz_e2ee_pass") || "";
      if (cachedKey) {
        try {
          await unlockWithAuthedSession(base, sessionData, false, cachedKey);
          return;
        } catch {
          sessionStorage.removeItem("zz_e2ee_pass");
        }
      }
      setAuthedSession(sessionData);
      const defaultId = sessionData.user.defaultVaultId;
      const hasDefault = sessionData.vaults.some((v) => v.vaultId === defaultId);
      setVaultId(hasDefault ? defaultId : sessionData.vaults[0]?.vaultId || defaultId);
      setStatus(
        sessionData.keyBundle
          ? "Passkey 身份验证已通过！请输入一次账号密码或恢复私钥，在本地解封你的端到端账本主密钥。"
          : "Passkey 身份验证已通过！该账号为旧版手动口令模式，请输入你的本地账本加密口令解锁。",
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : "Passkey 登录失败");
    } finally {
      setBusy(false);
    }
  };

  const handleDownloadRecoveryFile = () => {
    if (!createdRecoveryBackup) return;
    const u = createdRecoveryBackup.sessionData.user;
    const content = [
      "=== 知账 ZhiZhang · 端到端加密唯一恢复私钥 ===",
      `账号: ${u.username} (${u.displayName})`,
      `服务器: ${createdRecoveryBackup.base}`,
      `创建时间: ${new Date().toISOString()}`,
      "",
      `恢复私钥 (Recovery Private Key):`,
      createdRecoveryBackup.recoveryKey,
      "",
      "重要提醒：",
      "1. 服务端不存储此恢复私钥，也不保存你的明文账本内容。",
      "2. 平时直接使用登录密码即可自动解封账本；若忘记登录密码，全网只有此私钥可以恢复密码并找回账本。",
      "3. 如需在手机端知账 App 同步同一个云端账本，可在网页工作台「云端与安全」查看并复制你的数据主密钥作为同步加密口令。",
    ].join("\n");
    const blob = new Blob([content], { type: "text/plain;charset=utf-8" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = `zhizhang-recovery-key-${u.username}.txt`;
    a.click();
    URL.revokeObjectURL(a.href);
  };

  const handleConfirmRecoveryAndEnter = async () => {
    if (!createdRecoveryBackup) return;
    if (!recoveryConfirmed) {
      setError("请先勾选确认你已复制或下载保存好了恢复私钥");
      return;
    }
    setError("");
    setBusy(true);
    try {
      await unlockWithAuthedSession(
        createdRecoveryBackup.base,
        createdRecoveryBackup.sessionData,
        true,
        createdRecoveryBackup.masterKey,
      );
      setCreatedRecoveryBackup(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : "初始化账本失败");
    } finally {
      setBusy(false);
    }
  };

  const handleAccountSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError("");
    setStatus("");
    setBusy(true);
    try {
      const base = serverUrl.trim() || window.location.origin;

      if (pending2faTicket) {
        if (!totpCode.trim()) {
          setError("请输入验证器 6 位动态码或备用恢复码");
          setBusy(false);
          return;
        }
        const verified = await verify2faLogin(base, pending2faTicket, totpCode.trim());
        setPending2faTicket(null);
        setTotpCode("");
        if (verified.keyBundle?.wrappedByPassword && password) {
          const masterKey = await unwrapMasterKeyWithPassword(verified.keyBundle.wrappedByPassword, password);
          setPassword("");
          await unlockWithAuthedSession(base, verified, false, masterKey);
        } else {
          setAuthedSession(verified);
          setStatus("2FA 验证已通过！请输入你的加密口令以解锁账本。");
        }
        return;
      }

      if (authedSession) {
        const chosenId = vaultId.trim() || authedSession.user.defaultVaultId;
        const exists = authedSession.vaults.some((v) => v.vaultId === chosenId);
        let keyToUse = passphrase;
        if (unlockSecretInput.trim()) {
          keyToUse = await resolveKeyFromLoginSecret(base, authedSession, unlockSecretInput);
        } else if (!keyToUse) {
          throw new Error(
            authedSession.keyBundle && !useLegacyManualPass
              ? "请输入你的登录密码或恢复私钥（ZZRK-...）以本地解封主密钥"
              : "请输入该账本的本地端到端加密口令",
          );
        }
        await enterWorkspaceWithConn(
          {
            serverUrl: base,
            vaultId: chosenId,
            syncToken: "",
            passphrase: keyToUse,
            sessionToken: authedSession.sessionToken,
            user: authedSession.user,
          },
          !exists,
        );
        return;
      }

      if (accountAction === "recover") {
        if (!username.trim() || !recoveryKeyInput.trim() || recoveryNewPassword.length < 6) {
          setError("请完整填写用户名、恢复私钥 (ZZRK-...) 与 6+ 位新登录密码");
          setBusy(false);
          return;
        }
        const { authToken } = await deriveRecoverySecrets(recoveryKeyInput);
        const { recoveryTicket, wrappedByRecovery } = await fetchRecoveryKeyBundle(base, username.trim(), authToken);
        const masterKey = await unwrapMasterKeyWithRecoveryKey(wrappedByRecovery, recoveryKeyInput);
        const newWrappedByPassword = await wrapMasterKeyWithPassword(masterKey, recoveryNewPassword);
        await completeRecoveryPasswordReset(base, {
          recoveryTicket,
          newPassword: recoveryNewPassword,
          wrappedByPassword: newWrappedByPassword,
        });
        setPassword(recoveryNewPassword);
        setRecoveryKeyInput("");
        setRecoveryNewPassword("");
        setAccountAction("login");
        setStatus("登录密码已通过恢复私钥重置成功，主密钥信封已重新封装！请直接点击登录。");
        return;
      }

      if (!username.trim() || password.length < 6) {
        setError("请输入用户名（3+位）和登录密码（6+位）");
        setBusy(false);
        return;
      }

      if (accountAction === "setup-admin") {
        const { masterKey, recoveryKey, bundle } = await createAccountKeyBundle(password);
        const sessionData = await setupAdminAccount(base, {
          username: username.trim(),
          displayName: displayName.trim() || undefined,
          password,
          keyBundle: bundle,
        });
        setBootstrap((prev) =>
          prev ? { ...prev, initialized: true } : { initialized: true, allowSelfRegistration: true, autoDiscoverNewVaults: true },
        );
        setPassword("");
        setRecoveryConfirmed(false);
        setCopiedRecovery(false);
        setCreatedRecoveryBackup({ base, sessionData, masterKey, recoveryKey });
        return;
      }

      if (accountAction === "register") {
        const { masterKey, recoveryKey, bundle } = await createAccountKeyBundle(password);
        const sessionData = await registerAccount(base, {
          username: username.trim(),
          displayName: displayName.trim() || undefined,
          password,
          keyBundle: bundle,
        });
        setPassword("");
        setRecoveryConfirmed(false);
        setCopiedRecovery(false);
        setCreatedRecoveryBackup({ base, sessionData, masterKey, recoveryKey });
        return;
      }

      const loginRes = await loginAccount(base, username.trim(), password);
      if (loginRes.requires2fa && loginRes.pendingTicket) {
        setPending2faTicket(loginRes.pendingTicket);
        setStatus("密码已通过！请输入 2FA 验证器 6 位动态码或一次性备用恢复码完成登录。");
        setBusy(false);
        return;
      }

      if (!loginRes.sessionToken) throw new Error("服务端未签发会话令牌");
      const sessionPayload: AuthSessionPayload = {
        sessionToken: loginRes.sessionToken,
        user: loginRes.user,
        vaults: loginRes.vaults || [],
        keyBundle: loginRes.keyBundle,
      };
      if (loginRes.keyBundle?.wrappedByPassword && !useLegacyManualPass) {
        const masterKey = await unwrapMasterKeyWithPassword(loginRes.keyBundle.wrappedByPassword, password);
        setPassword("");
        await unlockWithAuthedSession(base, sessionPayload, false, masterKey);
        return;
      }

      setAuthedSession(sessionPayload);
      const defaultId = sessionPayload.user.defaultVaultId;
      const hasDefault = sessionPayload.vaults.some((v) => v.vaultId === defaultId);
      setVaultId(hasDefault ? defaultId : sessionPayload.vaults[0]?.vaultId || defaultId);
      setStatus("账号登录成功！该账号尚未启用主密钥信封（或你选择了手动口令），请输入账本端到端加密口令解锁。");
    } catch (err) {
      const msg = err instanceof Error ? err.message : "登录或解密失败";
      if (authedSession) {
        setError(`账号已登录（${authedSession.user.username}），当前账本「${vaultId}」解锁失败：${msg}`);
      } else {
        setError(msg);
      }
    } finally {
      setBusy(false);
    }
  };

  const handleEnterAdminOrFreshWorkspace = async (overrideVaultId?: string) => {
    if (!authedSession) return;
    setError("");
    setBusy(true);
    try {
      const base = serverUrl.trim() || window.location.origin;
      const targetId = overrideVaultId || authedSession.user.defaultVaultId;
      const exists = authedSession.vaults.some((v) => v.vaultId === targetId);
      const effectiveKey = passphrase.length >= 4 ? passphrase : `${authedSession.user.username}-local-key`;
      const conn: SyncConnection = {
        serverUrl: base,
        vaultId: targetId,
        syncToken: "",
        passphrase: effectiveKey,
        sessionToken: authedSession.sessionToken,
        user: authedSession.user,
      };
      if (!exists) {
        await enterWorkspaceWithConn(conn, true);
      } else {
        const freshBook = createEmptyBook();
        freshBook.settings.cloudSyncEnabled = true;
        freshBook.settings.cloudServerUrl = base;
        freshBook.settings.cloudVaultId = targetId;
        freshBook.settings.userName = authedSession.user.displayName;
        onUnlock(freshBook, conn, null);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : "进入失败");
    } finally {
      setBusy(false);
    }
  };

  const unlockWithParams = async (conn: SyncConnection, shouldCreate: boolean) => {
    setError("");
    setStatus("");
    setOfferCreateOnMissing(false);
    if (!conn.vaultId || conn.syncToken.length < 4 || conn.passphrase.length < 4) {
      setError(
        t(
          lang,
          "请填写账本 ID（至少 3 位）、访问令牌（至少 4 位）与端到端加密口令（至少 4 位）",
          "Vault ID (3+ chars), Sync Token (4+ chars), and E2EE Passphrase (4+ chars) are required.",
          "台帳 ID・トークン（4文字以上）・暗号化パスコード（4文字以上）が必要です。",
        ),
      );
      return;
    }

    setBusy(true);
    try {
      if (shouldCreate) {
        const freshBook = createEmptyBook();
        freshBook.settings.cloudSyncEnabled = true;
        freshBook.settings.cloudServerUrl = conn.serverUrl;
        freshBook.settings.cloudVaultId = conn.vaultId;
        const pushed = await pushCloudVault(conn, freshBook, null);
        if (pushed.conflict) {
          throw new Error("该账本 ID 已存在，请直接拉取解密。");
        }
        onUnlock(freshBook, conn, pushed.record?.version ?? 1);
      } else {
        await enterWorkspaceWithConn(conn, false);
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : "解锁失败";
      if (!shouldCreate && (msg.includes("not found") || msg.includes("404"))) {
        setOfferCreateOnMissing(true);
        setError(`云端尚无账本「${conn.vaultId}」。如果是首次使用，请点击下方「立即新建」。`);
      } else {
        setError(msg);
      }
    } finally {
      setBusy(false);
    }
  };

  const handleCloudSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    await unlockWithParams(
      {
        serverUrl: serverUrl.trim() || window.location.origin,
        vaultId: vaultId.trim(),
        syncToken: syncToken.trim(),
        passphrase,
      },
      createNew,
    );
  };

  const handleDemoQuickLogin = async () => {
    const demoConn: SyncConnection = {
      serverUrl: window.location.origin,
      vaultId: "demo-ledger",
      syncToken: "demo2026",
      passphrase: "demo2026",
    };
    await unlockWithParams(demoConn, false);
  };

  const handleTest = async () => {
    setError("");
    setStatus("");
    try {
      const h = await checkServerHealth(serverUrl);
      const b = await fetchAuthBootstrap(serverUrl).catch(() => null);
      if (b) setBootstrap(b);
      setStatus(`节点在线（协议 ${h.protocol || "cx2-e2ee"}）`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "连接失败");
    }
  };

  const handleFilePick = async (file: File | undefined) => {
    if (!file) return;
    setError("");
    const text = await file.text();
    try {
      const book = await parseBackupFileJson(text, passphrase || undefined);
      onUnlock(book, null, null);
    } catch (err) {
      if (err instanceof Error && err.message === "NEEDS_PASSPHRASE") {
        setPendingJson(text);
        setStatus("检测到 cx2 加密备份，请输入口令解锁。");
      } else {
        setError(err instanceof Error ? err.message : "无法解析文件");
      }
    }
  };

  const handleFileDecrypt = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!pendingJson) return;
    setError("");
    setBusy(true);
    try {
      const book = await parseBackupFileJson(pendingJson, passphrase);
      onUnlock(book, null, null);
    } catch (err) {
      setError(err instanceof Error ? err.message : "口令错误");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="unlock-shell">
      <section className="unlock-showcase">
        <div className="aurora-grid-pattern" />
        <div style={{ position: "relative", display: "flex", alignItems: "center", gap: 12 }}>
          <img src="/zhizhang.svg" alt="知账" style={{ width: 42, height: 42, borderRadius: 12 }} />
          <div>
            <div style={{ fontSize: 18, fontWeight: 800, letterSpacing: "-0.02em" }}>知账 ZhiZhang</div>
            <div style={{ fontSize: 12, color: "rgba(255,255,255,0.68)" }}>Privacy-First Personal Finance OS</div>
          </div>
        </div>

        <div style={{ position: "relative", maxWidth: 480 }}>
          <div
            style={{
              display: "inline-flex",
              alignItems: "center",
              gap: 6,
              padding: "5px 12px",
              borderRadius: 999,
              background: "rgba(45, 212, 191, 0.16)",
              border: "1px solid rgba(45, 212, 191, 0.35)",
              color: "#5eead4",
              fontSize: 12,
              fontWeight: 600,
              marginBottom: 16,
            }}
          >
            <ShieldCheck size={14} />
            多角色云账号 · 零知识自动同步
          </div>
          <h1 style={{ fontSize: "clamp(28px, 3vw, 38px)", lineHeight: 1.18, margin: "0 0 14px", letterSpacing: "-0.03em" }}>
            账号管权限与同步，端到端密钥服务端完全不管
          </h1>
          <p style={{ fontSize: 14.5, lineHeight: 1.65, color: "rgba(226,232,240,0.84)", margin: 0 }}>
            支持管理员（具备普通用户全部账本功能 + 系统运维控制台）与普通用户账号。只要有新流水或新同步库，云端自动合并同步，AES-256-GCM 加解密口令始终仅保存在你的设备本地。
          </p>
          <div className="showcase-floating-pills">
            <span className="float-pill">👑 管理员账号 + 全量个人账本</span>
            <span className="float-pill">🔄 变更/新库自动合并同步</span>
            <span className="float-pill">🔐 密钥不上云服务端不管</span>
          </div>
        </div>

        <div style={{ position: "relative", display: "grid", gridTemplateColumns: "1fr 1fr", gap: 12, maxWidth: 500 }}>
          <div className="showcase-card">
            <div style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, fontWeight: 700, marginBottom: 6 }}>
              <Users size={15} color="#5eead4" />
              管理员 &amp; 普通用户隔离
            </div>
            <div style={{ fontSize: 12, color: "rgba(226,232,240,0.72)", lineHeight: 1.5 }}>
              管理员可管理用户、配额、设备归属与审计日志，但无法解密普通用户的私有密文账本。
            </div>
          </div>
          <div className="showcase-card">
            <div style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, fontWeight: 700, marginBottom: 6 }}>
              <Smartphone size={15} color="#93c5fd" />
              手机端推新库自动认领
            </div>
            <div style={{ fontSize: 12, color: "rgba(226,232,240,0.72)", lineHeight: 1.5 }}>
              手机新推送上来的密文版本会在工作台自动检测拉取并合并，兼容原有 Sync Token。
            </div>
          </div>
        </div>
      </section>

      <section className="unlock-panel">
        <div className="unlock-form-card">
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 10 }}>
            <div>
              <h2 style={{ margin: 0, fontSize: 20, fontWeight: 800, letterSpacing: "-0.02em" }}>
                {createdRecoveryBackup
                  ? "备份你的唯一恢复私钥"
                  : authedSession
                    ? "解封并进入个人账本"
                    : accountAction === "recover"
                      ? "通过恢复私钥重置密码"
                      : accountAction === "setup-admin" && mode === "account"
                        ? "初始化管理员账号"
                        : t(lang, "登录知账工作台", "Unlock Cloud Vault", "ボールトを解除")}
              </h2>
              <div style={{ fontSize: 12.5, color: "var(--muted)", marginTop: 3 }}>
                {createdRecoveryBackup
                  ? "私钥仅展示这一次 · 服务端从不保存明文密钥"
                  : "账号密码自动解封主密钥 · 忘记密码只能用私钥恢复"}
              </div>
            </div>
            <div className="seg-control">
              {(["zh", "en", "ja"] as WebLang[]).map((item) => (
                <button key={item} type="button" className={lang === item ? "active" : ""} onClick={() => onChangeLang(item)}>
                  {item === "zh" ? "中" : item === "en" ? "EN" : "日"}
                </button>
              ))}
            </div>
          </div>

          {!hasWebCrypto && (
            <div className="badge badge-warn" style={{ padding: "10px 12px", borderRadius: 12, whiteSpace: "normal", lineHeight: 1.45 }}>
              当前浏览器未启用 WebCrypto：本机请用 <strong className="mono">http://localhost:8787</strong>；公网请配置 HTTPS。
            </div>
          )}

          <div className="tabs-pill" style={{ gridTemplateColumns: "repeat(3, 1fr)" }}>
            <button type="button" className={`tab-pill ${mode === "account" ? "active" : ""}`} onClick={() => setMode("account")}>
              <Users size={13} style={{ verticalAlign: "-2px", marginRight: 5 }} />
              账号登录
            </button>
            <button type="button" className={`tab-pill ${mode === "token" ? "active" : ""}`} onClick={() => setMode("token")}>
              <Cloud size={13} style={{ verticalAlign: "-2px", marginRight: 5 }} />
              令牌直连
            </button>
            <button type="button" className={`tab-pill ${mode === "file" ? "active" : ""}`} onClick={() => setMode("file")}>
              <FileUp size={13} style={{ verticalAlign: "-2px", marginRight: 5 }} />
              本地文件
            </button>
          </div>

          {mode === "account" && createdRecoveryBackup && (
            <div style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div
                style={{
                  padding: "13px 14px",
                  borderRadius: 14,
                  background: "var(--surface-2)",
                  border: "1px solid var(--primary)",
                  display: "flex",
                  flexDirection: "column",
                  gap: 10,
                }}
              >
                <div style={{ display: "flex", alignItems: "center", gap: 8, fontWeight: 700, fontSize: 13.5, color: "var(--primary)" }}>
                  <KeyRound size={16} />
                  你的端到端恢复私钥（Recovery Private Key）已生成
                </div>
                <div style={{ fontSize: 12.5, lineHeight: 1.55, color: "var(--text)" }}>
                  平时直接用<strong>登录密码</strong>即可自动解封账本。但服务端和管理员都无法解开你的密文；若日后忘记密码，<strong>全网只有下方这把恢复私钥能重置密码并找回账本</strong>：
                </div>
                <div
                  className="mono"
                  style={{
                    padding: "10px 12px",
                    borderRadius: 10,
                    background: "var(--bg)",
                    border: "1px dashed var(--primary)",
                    fontSize: 13,
                    fontWeight: 700,
                    letterSpacing: "0.03em",
                    wordBreak: "break-all",
                    userSelect: "all",
                  }}
                >
                  {createdRecoveryBackup.recoveryKey}
                </div>
                <div style={{ display: "flex", gap: 8 }}>
                  <button
                    type="button"
                    className="btn"
                    style={{ flex: 1 }}
                    onClick={() => {
                      void navigator.clipboard?.writeText(createdRecoveryBackup.recoveryKey);
                      setCopiedRecovery(true);
                    }}
                  >
                    {copiedRecovery ? <Check size={14} color="var(--primary)" /> : <Copy size={14} />}
                    {copiedRecovery ? "已复制到剪贴板" : "复制恢复私钥"}
                  </button>
                  <button type="button" className="btn btn-soft" style={{ flex: 1 }} onClick={handleDownloadRecoveryFile}>
                    <Download size={14} /> 下载私钥备份 (.txt)
                  </button>
                </div>
              </div>

              <label style={{ display: "flex", alignItems: "flex-start", gap: 8, fontSize: 12.5, color: "var(--text)", cursor: "pointer", lineHeight: 1.45 }}>
                <input
                  type="checkbox"
                  checked={recoveryConfirmed}
                  onChange={(e) => setRecoveryConfirmed(e.target.checked)}
                  style={{ marginTop: 3 }}
                />
                <span>我已妥善保存好此恢复私钥（如果同时忘记登录密码且丢失此私钥，将永久无法恢复数据）。</span>
              </label>

              <button
                type="button"
                className="btn btn-primary"
                disabled={busy}
                onClick={() => void handleConfirmRecoveryAndEnter()}
                style={{ padding: "12px 16px", width: "100%" }}
              >
                <ShieldCheck size={16} />
                <span>{busy ? "正在创建加密账本…" : "已安全备份，进入知账工作台"}</span>
                {!busy && <ArrowRight size={15} />}
              </button>
            </div>
          )}

          {mode === "account" && !createdRecoveryBackup && (
            <form onSubmit={handleAccountSubmit} style={{ display: "flex", flexDirection: "column", gap: 11 }}>
              {!authedSession && bootstrap && !bootstrap.initialized && accountAction !== "recover" && (
                <div className="badge badge-ok" style={{ padding: "8px 11px", borderRadius: 10, whiteSpace: "normal", justifyContent: "flex-start" }}>
                  <Crown size={14} />
                  当前节点尚未设置管理员，请先创建首个管理员账号（注册后将自动生成唯一恢复私钥）。
                </div>
              )}

              {bootstrap?.initialized && !authedSession && !pending2faTicket && (
                <div style={{ display: "flex", gap: 8 }}>
                  <button
                    type="button"
                    className={`btn ${accountAction === "login" ? "btn-primary" : ""}`}
                    style={{ flex: 1 }}
                    onClick={() => { setAccountAction("login"); setError(""); setStatus(""); }}
                  >
                    登录账号（管理员/普通）
                  </button>
                  {bootstrap.allowSelfRegistration && (
                    <button
                      type="button"
                      className={`btn ${accountAction === "register" ? "btn-primary" : ""}`}
                      style={{ flex: 1 }}
                      onClick={() => { setAccountAction("register"); setError(""); setStatus(""); }}
                    >
                      <UserPlus size={14} /> 注册账号
                    </button>
                  )}
                </div>
              )}

              <div className="field">
                <label>云端服务地址</label>
                <div style={{ display: "flex", gap: 8 }}>
                  <input className="input mono" value={serverUrl} onChange={(e) => setServerUrl(e.target.value)} />
                  <button type="button" className="btn" onClick={handleTest}>测速</button>
                </div>
              </div>

              {!authedSession && !pending2faTicket && accountAction === "recover" ? (
                <div style={{ padding: "12px", borderRadius: 12, background: "var(--surface-2)", border: "1px solid var(--border)", display: "flex", flexDirection: "column", gap: 10 }}>
                  <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
                    <strong style={{ fontSize: 13, display: "flex", alignItems: "center", gap: 6 }}>
                      <RotateCcw size={14} color="var(--primary)" /> 私钥恢复并重设登录密码
                    </strong>
                    <button
                      type="button"
                      className="btn"
                      style={{ padding: "3px 8px", fontSize: 11.5 }}
                      onClick={() => { setAccountAction("login"); setError(""); setStatus(""); }}
                    >
                      返回登录
                    </button>
                  </div>
                  <div className="field">
                    <label>用户名</label>
                    <input className="input" value={username} onChange={(e) => setUsername(e.target.value)} placeholder="输入你的用户名" />
                  </div>
                  <div className="field">
                    <label>注册时保存的恢复私钥 (ZZRK-...)</label>
                    <input
                      className="input mono"
                      autoComplete="off"
                      value={recoveryKeyInput}
                      onChange={(e) => setRecoveryKeyInput(e.target.value)}
                      placeholder="ZZRK-XXXXX-XXXXX-XXXXX-..."
                    />
                  </div>
                  <div className="field">
                    <label>设置新登录密码 (6+位)</label>
                    <input
                      className="input"
                      type="password"
                      autoComplete="new-password"
                      value={recoveryNewPassword}
                      onChange={(e) => setRecoveryNewPassword(e.target.value)}
                      placeholder="至少 6 位新密码"
                    />
                  </div>
                </div>
              ) : !authedSession && !pending2faTicket ? (
                <>
                  <div className="grid-2" style={{ gap: 10 }}>
                    <div className="field">
                      <label>用户名</label>
                      <input
                        className="input"
                        value={username}
                        onChange={(e) => setUsername(e.target.value)}
                        placeholder={accountAction === "setup-admin" ? "admin" : "输入用户名"}
                      />
                    </div>
                    <div className="field">
                      <label>登录密码 (6+位)</label>
                      <input
                        className="input"
                        type="password"
                        value={password}
                        onChange={(e) => setPassword(e.target.value)}
                        placeholder="••••••"
                      />
                    </div>
                  </div>
                  {(accountAction === "register" || accountAction === "setup-admin") && (
                    <>
                      <div className="field">
                        <label>显示昵称（可选）</label>
                        <input
                          className="input"
                          value={displayName}
                          onChange={(e) => setDisplayName(e.target.value)}
                          placeholder={accountAction === "setup-admin" ? "系统管理员" : "如：小陈"}
                        />
                      </div>
                      <div style={{ fontSize: 12, color: "var(--muted)", lineHeight: 1.5, padding: "2px 2px" }}>
                        注册后将在浏览器本地自动生成<strong>主加密密钥</strong>与<strong>唯一恢复私钥</strong>，无需额外设置第二套加密口令。
                      </div>
                    </>
                  )}
                </>
              ) : pending2faTicket ? (
                <div style={{ padding: "12px", borderRadius: 12, background: "var(--surface-2)", border: "1px solid var(--primary)" }}>
                  <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 8 }}>
                    <strong style={{ fontSize: 13 }}>两步验证 (2FA · {username})</strong>
                    <button
                      type="button"
                      className="btn"
                      style={{ padding: "3px 8px", fontSize: 11.5 }}
                      onClick={() => { setPending2faTicket(null); setTotpCode(""); setError(""); setStatus(""); }}
                    >
                      返回重登
                    </button>
                  </div>
                  <div className="field">
                    <label>6 位动态验证码 或 8 位一次性恢复码 (XXXX-XXXX)</label>
                    <input
                      className="input mono"
                      value={totpCode}
                      onChange={(e) => setTotpCode(e.target.value)}
                      placeholder="123456"
                      autoFocus
                    />
                  </div>
                </div>
              ) : authedSession ? (
                <div style={{ padding: "10px 12px", borderRadius: 12, background: "var(--surface-2)", border: "1px solid var(--border)", display: "flex", flexDirection: "column", gap: 8 }}>
                  <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
                    <span style={{ fontSize: 13, fontWeight: 700 }}>
                      {authedSession.user.role === "admin" ? "👑 管理员" : "👤 普通用户"}：{authedSession.user.displayName} (@{authedSession.user.username})
                    </span>
                    <button
                      type="button"
                      className="btn"
                      style={{ padding: "3px 8px", fontSize: 11.5 }}
                      onClick={() => { setAuthedSession(null); setUnlockSecretInput(""); setUseLegacyManualPass(false); }}
                    >
                      切换账号
                    </button>
                  </div>
                  <div className="field">
                    <label>选择或新建个人账本（会自动检测名下新库）</label>
                    {authedSession.vaults.length > 0 ? (
                      <select className="select mono" value={vaultId} onChange={(e) => setVaultId(e.target.value)}>
                        {!authedSession.vaults.some((v) => v.vaultId === authedSession.user.defaultVaultId) && (
                          <option value={authedSession.user.defaultVaultId}>
                            新建个人账本：{authedSession.user.defaultVaultId}
                          </option>
                        )}
                        {authedSession.vaults.map((v) => (
                          <option key={v.vaultId} value={v.vaultId}>
                            {v.vaultId} (v{v.version} · {v.entryCount} 笔)
                          </option>
                        ))}
                      </select>
                    ) : (
                      <input className="input mono" value={vaultId} onChange={(e) => setVaultId(e.target.value)} />
                    )}
                  </div>
                  <div className="field">
                    <label>
                      {authedSession.keyBundle && !useLegacyManualPass
                        ? "输入账号登录密码或恢复私钥 (ZZRK-...) 本地解封主密钥"
                        : "输入该账本的本地端到端加密口令"}
                    </label>
                    <input
                      className="input"
                      type="password"
                      autoComplete="off"
                      value={unlockSecretInput}
                      onChange={(e) => setUnlockSecretInput(e.target.value)}
                      placeholder={authedSession.keyBundle && !useLegacyManualPass ? "登录密码 或 ZZRK-..." : "输入本地加密口令"}
                    />
                  </div>
                  {authedSession.keyBundle && (
                    <label style={{ display: "flex", alignItems: "center", gap: 6, fontSize: 12, color: "var(--muted)", cursor: "pointer" }}>
                      <input
                        type="checkbox"
                        checked={useLegacyManualPass}
                        onChange={(e) => setUseLegacyManualPass(e.target.checked)}
                      />
                      <span>打开手机端独立口令加密的旧账本（不走账号主密钥信封）</span>
                    </label>
                  )}
                </div>
              ) : null}

              <button className="btn btn-primary" type="submit" disabled={busy} style={{ padding: "12px 16px", marginTop: 4, width: "100%" }}>
                {accountAction === "recover" ? (
                  <RotateCcw size={16} />
                ) : authedSession ? (
                  <Lock size={16} />
                ) : accountAction === "setup-admin" ? (
                  <Crown size={16} />
                ) : (
                  <Lock size={16} />
                )}
                <span>
                  {busy
                    ? "正在处理与本地加解密…"
                    : pending2faTicket
                      ? "提交 2FA 验证并解封账本"
                      : authedSession
                        ? "本地解封所选账本并进入"
                        : accountAction === "recover"
                          ? "用恢复私钥验证并重设密码"
                          : accountAction === "setup-admin"
                            ? "初始化管理员并生成恢复私钥"
                            : accountAction === "register"
                              ? "注册账号并生成恢复私钥"
                              : "登录并自动解封进入"}
                </span>
                {!busy && <ArrowRight size={15} />}
              </button>

              {bootstrap?.initialized && !authedSession && !pending2faTicket && accountAction === "login" && (
                <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                  <button
                    type="button"
                    className="btn btn-soft"
                    disabled={busy}
                    onClick={() => void handlePasskeySignIn()}
                    style={{ width: "100%", padding: "10px 14px" }}
                  >
                    <Fingerprint size={16} color="var(--primary)" />
                    使用 Passkey 通行密钥免 2FA 登录
                  </button>
                  <button
                    type="button"
                    className="btn"
                    disabled={busy}
                    onClick={() => { setAccountAction("recover"); setError(""); setStatus(""); }}
                    style={{ width: "100%", padding: "8px 12px", fontSize: 12.5 }}
                  >
                    <KeyRound size={14} color="var(--primary)" />
                    忘记登录密码？只能通过恢复私钥重置
                  </button>
                </div>
              )}

              {authedSession && error && (
                <button
                  type="button"
                  className="btn btn-soft"
                  disabled={busy}
                  onClick={() => void handleEnterAdminOrFreshWorkspace()}
                  style={{ width: "100%", padding: "10px 14px", fontSize: 12.5 }}
                >
                  <PlusCircle size={14} />
                  {authedSession.vaults.some((v) => v.vaultId === authedSession.user.defaultVaultId)
                    ? "暂不解密旧库，直接以空白工作台进入（可进系统管理）"
                    : `初始化我的账本 (${authedSession.user.defaultVaultId}) 并直接进入`}
                </button>
              )}

              {isLocalHost && (
                <button
                  type="button"
                  className="btn"
                  disabled={busy}
                  onClick={handleDemoQuickLogin}
                  style={{ width: "100%", padding: "9px 14px", fontSize: 12.5 }}
                >
                  <Sparkles size={14} color="var(--primary)" />
                  一键进入本地演示账本 (demo-ledger)
                </button>
              )}
            </form>
          )}

          {mode === "token" && (
            <form onSubmit={handleCloudSubmit} style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="field">
                <label>云端服务地址</label>
                <div style={{ display: "flex", gap: 8 }}>
                  <input className="input mono" value={serverUrl} onChange={(e) => setServerUrl(e.target.value)} />
                  <button type="button" className="btn" onClick={handleTest}>测速</button>
                </div>
              </div>
              <div className="grid-2" style={{ gap: 10 }}>
                <div className="field">
                  <label>账本 ID</label>
                  <input className="input mono" value={vaultId} onChange={(e) => setVaultId(e.target.value)} />
                </div>
                <div className="field">
                  <label>访问令牌 (Sync Token)</label>
                  <input className="input" type="password" value={syncToken} onChange={(e) => setSyncToken(e.target.value)} />
                </div>
              </div>
              <div className="field">
                <label>端到端加密口令 (仅本机加解密)</label>
                <input className="input" type="password" value={passphrase} onChange={(e) => setPassphrase(e.target.value)} />
              </div>
              <label style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 12.5, color: "var(--muted)", cursor: "pointer" }}>
                <input type="checkbox" checked={createNew} onChange={(e) => setCreateNew(e.target.checked)} />
                <span>首次使用该账本 ID：初始化云端空白加密保险库</span>
              </label>
              <button className="btn btn-primary" type="submit" disabled={busy} style={{ padding: "12px 16px", width: "100%" }}>
                {createNew ? <PlusCircle size={16} /> : <Lock size={16} />}
                <span>{busy ? "正在本地派生密钥…" : createNew ? "创建并加密上传" : "拉取并本地解密"}</span>
              </button>
              {offerCreateOnMissing && (
                <button
                  type="button"
                  className="btn btn-soft"
                  disabled={busy}
                  onClick={() =>
                    unlockWithParams(
                      { serverUrl: serverUrl.trim() || window.location.origin, vaultId: vaultId.trim(), syncToken: syncToken.trim(), passphrase },
                      true,
                    )
                  }
                  style={{ width: "100%" }}
                >
                  <PlusCircle size={15} /> 立即新建「{vaultId.trim()}」云端账本
                </button>
              )}
            </form>
          )}

          {mode === "file" && (
            <form onSubmit={handleFileDecrypt} style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="field">
                <label>选择知账导出文件 (.json)</label>
                <input className="input" type="file" accept=".json,application/json" onChange={(e) => handleFilePick(e.target.files?.[0])} />
              </div>
              {pendingJson && (
                <>
                  <div className="field">
                    <label>备份加密口令</label>
                    <input className="input" type="password" value={passphrase} onChange={(e) => setPassphrase(e.target.value)} />
                  </div>
                  <button className="btn btn-primary" type="submit" disabled={busy} style={{ width: "100%", padding: "12px 16px" }}>
                    <KeyRound size={16} /> 本地解密并进入工作台
                  </button>
                </>
              )}
            </form>
          )}

          {status && (
            <div className="badge badge-ok" style={{ padding: "9px 12px", borderRadius: 12, whiteSpace: "normal", lineHeight: 1.45 }}>
              {status}
            </div>
          )}
          {error && (
            <div
              className="badge"
              style={{
                padding: "9px 12px",
                borderRadius: 12,
                background: "var(--danger-soft)",
                color: "var(--danger)",
                whiteSpace: "normal",
                lineHeight: 1.45,
                wordBreak: "break-word",
              }}
            >
              {error}
            </div>
          )}
        </div>
      </section>
    </div>
  );
};

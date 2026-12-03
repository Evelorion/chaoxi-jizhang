import React, { useCallback, useEffect, useState } from "react";
import QRCode from "qrcode";
import { Copy, Eye, EyeOff, Fingerprint, KeyRound, Laptop, LogOut, Plus, RotateCcw, ShieldCheck, ShieldOff, Trash2 } from "lucide-react";
import {
  beginPasskeyRegister,
  deleteMyPasskey,
  disableMy2fa,
  enableMy2fa,
  fetchMySecurity,
  fetchMySessions,
  finishPasskeyRegister,
  revokeOtherSessions,
  revokeSingleSession,
  setupMy2fa,
  updateMyKeyBundle,
  type CloudUser,
  type SecuritySummary,
  type SessionItem,
} from "../lib/syncApi";
import { wrapExistingMasterKeyBundle } from "../lib/vaultCipher";
import { createBrowserPasskey, isPasskeySupported } from "../lib/webauthn";

interface SecurityPanelProps {
  serverUrl: string;
  sessionToken: string;
  user?: CloudUser;
  masterKey: string;
  onUserUpdated?: (user: CloudUser) => void;
  onNotify: (msg: string, err?: boolean) => void;
}

export const SecurityPanel: React.FC<SecurityPanelProps> = ({
  serverUrl,
  sessionToken,
  user,
  masterKey,
  onUserUpdated,
  onNotify,
}) => {
  const [sec, setSec] = useState<SecuritySummary | null>(null);
  const [sessions, setSessions] = useState<SessionItem[]>([]);
  const [busy, setBusy] = useState(false);

  // Recovery key / master key management
  const [rotatePassword, setRotatePassword] = useState("");
  const [freshRecoveryKey, setFreshRecoveryKey] = useState<string | null>(null);
  const [showMasterKey, setShowMasterKey] = useState(false);

  // Passkey state
  const [pkLabel, setPkLabel] = useState(() =>
    navigator.platform?.includes("Mac")
      ? "Mac Touch ID / Safari"
      : navigator.platform?.includes("Win")
        ? "Windows Hello 本机密钥"
        : "生物识别 / 硬件 Passkey",
  );

  // 2FA setup state
  const [setupSecret, setSetupSecret] = useState<string | null>(null);
  const [qrDataUrl, setQrDataUrl] = useState<string | null>(null);
  const [verifyCode, setVerifyCode] = useState("");
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);
  const [disablePrompt, setDisablePrompt] = useState(false);
  const [disableSecret, setDisableSecret] = useState("");

  const reload = useCallback(async () => {
    try {
      const [summary, sessRes] = await Promise.all([
        fetchMySecurity(serverUrl, sessionToken),
        fetchMySessions(serverUrl, sessionToken),
      ]);
      setSec(summary);
      setSessions(sessRes.sessions);
    } catch {
      // Ignore if session expired
    }
  }, [serverUrl, sessionToken]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const handleRegisterPasskey = async () => {
    if (!isPasskeySupported()) {
      onNotify("当前浏览器不支持 WebAuthn Passkey", true);
      return;
    }
    if (window.location.hostname === "127.0.0.1") {
      onNotify("Passkey 需要通过 http://localhost:8787 或 HTTPS 域名访问，不能用 127.0.0.1", true);
      return;
    }
    setBusy(true);
    try {
      const { challengeId, options } = await beginPasskeyRegister(serverUrl, sessionToken);
      const cred = await createBrowserPasskey(options);
      await finishPasskeyRegister(serverUrl, sessionToken, challengeId, pkLabel.trim() || "Passkey", cred);
      onNotify("已绑定 Passkey 通行密钥，下次可直接指纹/面容免密登录");
      await reload();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "绑定 Passkey 失败", true);
    } finally {
      setBusy(false);
    }
  };

  const handleDeletePasskey = async (id: string, label: string) => {
    if (!window.confirm(`确认移除通行密钥「${label}」？`)) return;
    try {
      await deleteMyPasskey(serverUrl, sessionToken, id);
      onNotify("已移除 Passkey");
      await reload();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "移除失败", true);
    }
  };

  const handleBegin2faSetup = async () => {
    setBusy(true);
    try {
      const res = await setupMy2fa(serverUrl, sessionToken);
      setSetupSecret(res.secret);
      setRecoveryCodes(null);
      setVerifyCode("");
      const dataUrl = await QRCode.toDataURL(res.otpauthUri, {
        width: 188,
        margin: 1,
        color: { dark: "#14171c", light: "#ffffff" },
      });
      setQrDataUrl(dataUrl);
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "初始化 2FA 失败", true);
    } finally {
      setBusy(false);
    }
  };

  const handleEnable2fa = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!verifyCode.trim()) return;
    setBusy(true);
    try {
      const res = await enableMy2fa(serverUrl, sessionToken, verifyCode.trim());
      setRecoveryCodes(res.recoveryCodes);
      setSetupSecret(null);
      setQrDataUrl(null);
      setVerifyCode("");
      onNotify("已开启 2FA 两步验证，请务必妥善保存下方备用恢复码！");
      await reload();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "验证码校验失败", true);
    } finally {
      setBusy(false);
    }
  };

  const handleDisable2fa = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!disableSecret.trim()) return;
    setBusy(true);
    try {
      const val = disableSecret.trim();
      const params = /^\d{6}$/.test(val) ? { code: val } : { password: val };
      await disableMy2fa(serverUrl, sessionToken, params);
      setDisablePrompt(false);
      setDisableSecret("");
      setRecoveryCodes(null);
      onNotify("已关闭 2FA 两步验证");
      await reload();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "关闭失败", true);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="grid-2" style={{ marginTop: 18 }}>
      {/* Passkey Card */}
      <section className="card">
        <div className="card-head">
          <h3 className="card-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <Fingerprint size={18} color="var(--primary)" />
            Passkey 通行密钥 (WebAuthn)
          </h3>
          <span className="badge badge-primary num">{sec?.passkeys.length || 0} 把已绑定</span>
        </div>
        <p style={{ fontSize: 12.5, color: "var(--muted)", marginTop: 0, lineHeight: 1.55 }}>
          使用设备的 Windows Hello、Touch ID、Face ID 或硬件密钥直接免密登录；绑定后无需输入账户密码与 2FA。
        </p>

        <div style={{ display: "flex", gap: 8, marginBottom: 14 }}>
          <input
            className="input"
            value={pkLabel}
            onChange={(e) => setPkLabel(e.target.value)}
            placeholder="设备名称（如：MacBook Touch ID）"
          />
          <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void handleRegisterPasskey()}>
            <Plus size={15} /> 绑定 Passkey
          </button>
        </div>

        <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
          {(sec?.passkeys || []).map((p) => (
            <div key={p.id} className="ledger-row" style={{ cursor: "default" }}>
              <div>
                <div className="ledger-title">{p.label}</div>
                <div className="ledger-meta">
                  <span className="mono">{p.alg === -7 ? "ES256 (P-256)" : "RS256"}</span>
                  <span>· 添加 {p.createdAt.slice(0, 10)}</span>
                  {p.lastUsedAt && <span>· 最近使用 {p.lastUsedAt.slice(5, 16).replace("T", " ")}</span>}
                </div>
              </div>
              <button
                type="button"
                className="btn btn-danger"
                style={{ padding: "5px 9px", fontSize: 12 }}
                onClick={() => void handleDeletePasskey(p.id, p.label)}
              >
                <Trash2 size={13} />
              </button>
            </div>
          ))}
          {(!sec || sec.passkeys.length === 0) && (
            <div style={{ padding: 18, borderRadius: 12, background: "var(--surface-2)", color: "var(--muted)", fontSize: 12.5, textAlign: "center" }}>
              尚未绑定 Passkey，点击上方按钮即可在本机快速添加。
            </div>
          )}
        </div>
      </section>

      {/* 2FA TOTP Card */}
      <section className="card">
        <div className="card-head">
          <h3 className="card-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <KeyRound size={18} color="var(--primary)" />
            两步验证 (2FA · TOTP)
          </h3>
          <span className={`badge ${sec?.totpEnabled ? "badge-ok" : ""}`}>
            {sec?.totpEnabled ? `已保护 · 剩 ${sec.recoveryRemaining} 个恢复码` : "未开启"}
          </span>
        </div>

        {!sec?.totpEnabled && !setupSecret && (
          <div>
            <p style={{ fontSize: 12.5, color: "var(--muted)", marginTop: 0, lineHeight: 1.55 }}>
              兼容 Google Authenticator、Microsoft Authenticator、Apple 密码、1Password 与 Bitwarden（完全离线生成二维码，密钥不经过第三方接口）。
            </p>
            <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void handleBegin2faSetup()}>
              <ShieldCheck size={15} /> 开启 2FA 动态验证
            </button>
          </div>
        )}

        {setupSecret && (
          <form onSubmit={handleEnable2fa} style={{ display: "flex", flexDirection: "column", gap: 12 }}>
            <div style={{ display: "flex", gap: 14, alignItems: "center", flexWrap: "wrap", padding: 12, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
              {qrDataUrl && <img src={qrDataUrl} alt="2FA QR" style={{ width: 132, height: 132, borderRadius: 10, background: "#fff", padding: 4 }} />}
              <div style={{ flex: 1, minWidth: 180 }}>
                <div style={{ fontSize: 12.5, fontWeight: 700, marginBottom: 6 }}>1. 使用验证器 App 扫描二维码</div>
                <div style={{ fontSize: 12, color: "var(--muted)", marginBottom: 6 }}>或手动输入 Base32 密钥：</div>
                <div style={{ display: "flex", gap: 6, alignItems: "center" }}>
                  <code className="mono" style={{ fontSize: 11.5, padding: "4px 8px", borderRadius: 8, background: "var(--surface)", border: "1px solid var(--border)", wordBreak: "break-all" }}>
                    {setupSecret}
                  </code>
                  <button
                    type="button"
                    className="btn"
                    style={{ padding: "4px 8px", fontSize: 11.5 }}
                    onClick={() => {
                      navigator.clipboard?.writeText(setupSecret);
                      onNotify("已复制 2FA 密钥");
                    }}
                  >
                    <Copy size={12} />
                  </button>
                </div>
              </div>
            </div>
            <div style={{ display: "flex", gap: 8 }}>
              <input
                className="input mono"
                value={verifyCode}
                onChange={(e) => setVerifyCode(e.target.value)}
                placeholder="2. 输入验证器显示的 6 位数字"
                maxLength={6}
              />
              <button type="submit" className="btn btn-primary" disabled={busy}>确认激活</button>
              <button type="button" className="btn" onClick={() => { setSetupSecret(null); setQrDataUrl(null); }}>取消</button>
            </div>
          </form>
        )}

        {recoveryCodes && (
          <div style={{ marginTop: 12, padding: 12, borderRadius: 14, background: "var(--warn-soft)", border: "1px solid var(--warn)" }}>
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 8 }}>
              <strong style={{ fontSize: 13 }}>一次性备用恢复码（仅展示本次，丢失手机时使用）</strong>
              <button
                type="button"
                className="btn"
                style={{ padding: "4px 9px", fontSize: 11.5 }}
                onClick={() => {
                  navigator.clipboard?.writeText(recoveryCodes.join("\n"));
                  onNotify("已复制全部 8 组恢复码");
                }}
              >
                <Copy size={12} /> 复制全部
              </button>
            </div>
            <div style={{ display: "grid", gridTemplateColumns: "repeat(2, 1fr)", gap: 6 }}>
              {recoveryCodes.map((c) => (
                <code key={c} className="mono" style={{ padding: "5px 8px", borderRadius: 8, background: "var(--surface)", fontSize: 12.5, textAlign: "center" }}>
                  {c}
                </code>
              ))}
            </div>
          </div>
        )}

        {sec?.totpEnabled && (
          <div style={{ marginTop: 10 }}>
            {!disablePrompt ? (
              <button type="button" className="btn btn-danger" onClick={() => setDisablePrompt(true)}>
                <ShieldOff size={14} /> 关闭 2FA 两步验证
              </button>
            ) : (
              <form onSubmit={handleDisable2fa} style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                <input
                  className="input"
                  type="password"
                  value={disableSecret}
                  onChange={(e) => setDisableSecret(e.target.value)}
                  placeholder="输入登录密码或当前 6 位动态码以关闭"
                  style={{ flex: 1, minWidth: 180 }}
                />
                <button type="submit" className="btn btn-danger" disabled={busy}>确认关闭</button>
                <button type="button" className="btn" onClick={() => setDisablePrompt(false)}>取消</button>
              </form>
            )}
          </div>
        )}
      </section>

      <section className="card" style={{ gridColumn: "1 / -1" }}>
        <div className="card-head">
          <h3 className="card-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <KeyRound size={18} color="var(--primary)" />
            端到端主密钥与恢复私钥
          </h3>
          <span className={`badge ${user?.hasKeyBundle ? "badge-ok" : "badge-warn"}`}>
            {user?.hasKeyBundle ? "已启用私钥恢复信封" : "旧版手动口令模式"}
          </span>
        </div>
        <p style={{ fontSize: 12.5, color: "var(--muted)", margin: "0 0 12px", lineHeight: 1.55 }}>
          {user?.hasKeyBundle
            ? "平时使用登录密码即可在本地自动解封数据主密钥；若忘记登录密码，全网（含管理员）只有注册时生成的「恢复私钥 (ZZRK-...)」能重置密码并找回账本。"
            : "该账号为旧版手动加密口令模式。输入当前登录密码即可一键升级：保留现有账本加解密口令并生成唯一恢复私钥。"}
        </p>

        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (rotatePassword.length < 6) {
              onNotify("请输入当前登录密码（至少 6 位）", true);
              return;
            }
            setBusy(true);
            void (async () => {
              const resBundle = await wrapExistingMasterKeyBundle(masterKey, rotatePassword);
              const apiRes = await updateMyKeyBundle(serverUrl, sessionToken, {
                currentPassword: rotatePassword,
                keyBundle: resBundle.bundle,
              });
              setFreshRecoveryKey(resBundle.recoveryKey);
              setRotatePassword("");
              onUserUpdated?.(apiRes.user);
              onNotify(user?.hasKeyBundle ? "已轮换生成新的恢复私钥，旧恢复私钥已作废" : "已升级为私钥恢复信封模式");
            })()
              .catch((err) => onNotify(err instanceof Error ? err.message : "操作失败", true))
              .finally(() => setBusy(false));
          }}
          style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center" }}
        >
          <input
            className="input"
            type="password"
            autoComplete="current-password"
            value={rotatePassword}
            onChange={(e) => setRotatePassword(e.target.value)}
            placeholder="输入当前登录密码确认"
            style={{ flex: 1, minWidth: 190 }}
          />
          <button type="submit" className="btn btn-soft" disabled={busy}>
            <RotateCcw size={14} />
            {user?.hasKeyBundle ? "轮换生成新恢复私钥" : "升级并生成恢复私钥"}
          </button>
          <button
            type="button"
            className="btn"
            onClick={() => setShowMasterKey((v) => !v)}
          >
            {showMasterKey ? <EyeOff size={14} /> : <Eye size={14} />}
            {showMasterKey ? "隐藏数据主密钥" : "查看手机互通主密钥"}
          </button>
        </form>

        {freshRecoveryKey && (
          <div style={{ marginTop: 12, padding: 12, borderRadius: 12, background: "var(--warn-soft)", border: "1px solid var(--warn)" }}>
            <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 6 }}>
              <strong style={{ fontSize: 13 }}>新恢复私钥（请立即保存，关闭后不再完整展示）</strong>
              <button
                type="button"
                className="btn"
                style={{ padding: "4px 9px", fontSize: 11.5 }}
                onClick={() => {
                  void navigator.clipboard?.writeText(freshRecoveryKey);
                  onNotify("已复制新恢复私钥");
                }}
              >
                <Copy size={12} /> 复制
              </button>
            </div>
            <code className="mono" style={{ fontSize: 12.5, fontWeight: 700, wordBreak: "break-all" }}>
              {freshRecoveryKey}
            </code>
          </div>
        )}

        {showMasterKey && (
          <div style={{ marginTop: 10, padding: 10, borderRadius: 10, background: "var(--surface-2)", border: "1px solid var(--border)", display: "flex", justifyContent: "space-between", alignItems: "center", gap: 10, flexWrap: "wrap" }}>
            <div style={{ fontSize: 12, color: "var(--muted)" }}>
              手机端「知账 App」云同步口令：
              <code className="mono" style={{ marginLeft: 8, color: "var(--text)", wordBreak: "break-all" }}>{masterKey}</code>
            </div>
            <button
              type="button"
              className="btn"
              style={{ padding: "4px 9px", fontSize: 11.5 }}
              onClick={() => {
                void navigator.clipboard?.writeText(masterKey);
                onNotify("已复制本地数据主密钥");
              }}
            >
              <Copy size={12} /> 复制主密钥
            </button>
          </div>
        )}
      </section>

      <section className="card" style={{ gridColumn: "1 / -1" }}>
        <div className="card-head">
          <h3 className="card-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <Laptop size={18} color="var(--primary)" />
            已登录设备与活跃会话 ({sessions.length})
          </h3>
          {sessions.length > 1 && (
            <button
              type="button"
              className="btn btn-danger"
              onClick={() => {
                if (!window.confirm("确认下线除当前设备以外的全部登录会话？")) return;
                void revokeOtherSessions(serverUrl, sessionToken).then(() => {
                  onNotify("已下线其他全部设备会话");
                  return reload();
                });
              }}
            >
              <LogOut size={14} /> 踢出其他全部设备
            </button>
          )}
        </div>
        <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
          {sessions.map((s) => (
            <div key={s.id} className="ledger-row" style={{ cursor: "default" }}>
              <div style={{ minWidth: 0 }}>
                <div className="ledger-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
                  <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                    {s.userAgent || "未知浏览器客户端"}
                  </span>
                  {s.isCurrent && <span className="badge badge-ok">当前设备</span>}
                </div>
                <div className="ledger-meta">
                  <span className="mono">IP: {s.ip || "-"}</span>
                  <span className="mono">· 登录 {s.createdAt.slice(0, 16).replace("T", " ")}</span>
                  <span className="mono">· 有效至 {s.expiresAt.slice(0, 10)}</span>
                </div>
              </div>
              {!s.isCurrent && (
                <button
                  type="button"
                  className="btn btn-danger"
                  style={{ padding: "5px 9px", fontSize: 12 }}
                  onClick={() => {
                    void revokeSingleSession(serverUrl, sessionToken, s.id).then(() => {
                      onNotify("已强制下线该设备");
                      return reload();
                    });
                  }}
                >
                  下线
                </button>
              )}
            </div>
          ))}
        </div>
      </section>
    </div>
  );
};

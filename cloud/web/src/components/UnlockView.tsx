import React, { useState } from "react";
import { Cloud, FileUp, Lock, PlusCircle, ShieldCheck } from "lucide-react";
import type { LedgerBook } from "../types/ledger";
import { createEmptyBook } from "../types/ledger";
import { checkServerHealth, pullCloudVault, pushCloudVault, type SyncConnection } from "../lib/syncApi";
import { parseBackupFileJson } from "../lib/vaultCipher";
import { t, type WebLang } from "../lib/i18n";

interface Props {
  lang: WebLang;
  onChangeLang: (lang: WebLang) => void;
  onUnlock: (book: LedgerBook, conn: SyncConnection | null, cloudVersion: number | null) => void;
}

export const UnlockView: React.FC<Props> = ({ lang, onChangeLang, onUnlock }) => {
  const [mode, setMode] = useState<"cloud" | "file">("cloud");
  const [serverUrl, setServerUrl] = useState(
    () => localStorage.getItem("zz_server_url") || window.location.origin,
  );
  const [vaultId, setVaultId] = useState(() => localStorage.getItem("zz_vault_id") || "my-ledger");
  const [syncToken, setSyncToken] = useState("");
  const [passphrase, setPassphrase] = useState("");
  const [createNew, setCreateNew] = useState(false);
  const [busy, setBusy] = useState(false);
  const [status, setStatus] = useState("");
  const [error, setError] = useState("");
  const [pendingJson, setPendingJson] = useState<string | null>(null);

  const handleTest = async () => {
    setError("");
    setStatus("");
    try {
      const h = await checkServerHealth(serverUrl);
      setStatus(
        t(
          lang,
          `连接成功（协议 ${h.protocol || "cx2-e2ee"}）`,
          `Connected (${h.protocol || "cx2-e2ee"})`,
          `接続成功（${h.protocol || "cx2-e2ee"}）`,
        ),
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : "连接失败");
    }
  };

  const handleCloudSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError("");
    setStatus("");
    const conn: SyncConnection = {
      serverUrl: serverUrl.trim() || window.location.origin,
      vaultId: vaultId.trim(),
      syncToken: syncToken.trim(),
      passphrase,
    };
    if (!conn.vaultId || conn.syncToken.length < 4 || conn.passphrase.length < 4) {
      setError(
        t(
          lang,
          "请填写账本 ID、访问令牌（至少 4 位）与端到端加密口令（至少 4 位）",
          "Vault ID, Sync Token (4+ chars), and E2EE Passphrase (4+ chars) are required.",
          "台帳 ID・トークン（4文字以上）・暗号化パスコード（4文字以上）が必要です。",
        ),
      );
      return;
    }

    setBusy(true);
    try {
      localStorage.setItem("zz_server_url", conn.serverUrl);
      localStorage.setItem("zz_vault_id", conn.vaultId);

      if (createNew) {
        const freshBook = createEmptyBook();
        freshBook.settings.cloudSyncEnabled = true;
        freshBook.settings.cloudServerUrl = conn.serverUrl;
        freshBook.settings.cloudVaultId = conn.vaultId;
        const pushed = await pushCloudVault(conn, freshBook, null);
        if (pushed.conflict) {
          throw new Error(
            t(
              lang,
              "该账本 ID 已在云端存在，请取消「新建」直接拉取解锁。",
              "Vault already exists on server. Uncheck 'Create New' to pull it.",
              "この台帳 ID は既に存在します。「新規作成」を外して取得してください。",
            ),
          );
        }
        onUnlock(freshBook, conn, pushed.record?.version ?? 1);
      } else {
        const { record, book } = await pullCloudVault(conn);
        onUnlock(book, conn, record.version);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : "解锁失败");
    } finally {
      setBusy(false);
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
        setStatus(t(lang, "检测到 cx2 加密备份，请输入口令解锁。", "Encrypted cx2 backup detected. Enter passphrase.", "暗号化 cx2 バックアップです。パスコードを入力してください。"));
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
    <div className="unlock-page">
      <div className="unlock-card">
        <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
          <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
            <img src="/zhizhang.svg" alt="知账" style={{ width: 44, height: 44, borderRadius: 14 }} />
            <div>
              <div style={{ fontSize: 20, fontWeight: 800 }}>
                {t(lang, "知账 · 云端端到端工作台", "ZhiZhang · E2EE Web", "知帳 · クラウド Web")}
              </div>
              <div style={{ fontSize: 12.5, color: "var(--muted)" }}>
                {t(lang, "Android / Web 零知识加密同步", "Zero-Knowledge Sync for Android & Web", "Android・Web ゼロ知識暗号化同期")}
              </div>
            </div>
          </div>
          <select
            className="select"
            style={{ width: "auto", padding: "6px 10px", fontSize: 12.5 }}
            value={lang}
            onChange={(e) => onChangeLang(e.target.value as WebLang)}
          >
            <option value="zh">简体中文</option>
            <option value="en">English</option>
            <option value="ja">日本語</option>
          </select>
        </div>

        <div className="badge badge-ok" style={{ padding: "8px 12px", borderRadius: 14, width: "100%", justifyContent: "flex-start" }}>
          <ShieldCheck size={16} />
          <span>
            {t(
              lang,
              "PBKDF2 (210,000次) + AES-256-GCM 仅在浏览器本地加解密，服务器不接触明文。",
              "PBKDF2 (210k) + AES-256-GCM runs locally in browser. Server only stores ciphertext.",
              "PBKDF2 (21万回) + AES-256-GCM をブラウザ内で実行し、サーバーには暗号文のみ保存。",
            )}
          </span>
        </div>

        <div className="tabs-pill">
          <button type="button" className={`tab-pill ${mode === "cloud" ? "active" : ""}`} onClick={() => setMode("cloud")}>
            <Cloud size={14} style={{ verticalAlign: "-2px", marginRight: 5 }} />
            {t(lang, "连接云端保险库", "Cloud Vault", "クラウド連携")}
          </button>
          <button type="button" className={`tab-pill ${mode === "file" ? "active" : ""}`} onClick={() => setMode("file")}>
            <FileUp size={14} style={{ verticalAlign: "-2px", marginRight: 5 }} />
            {t(lang, "打开本地备份", "Local Backup", "ローカル復元")}
          </button>
        </div>

        {mode === "cloud" ? (
          <form onSubmit={handleCloudSubmit} style={{ display: "flex", flexDirection: "column", gap: 12 }}>
            <div className="field">
              <label>{t(lang, "云端服务地址", "Server URL", "サーバー URL")}</label>
              <div style={{ display: "flex", gap: 8 }}>
                <input
                  className="input"
                  value={serverUrl}
                  onChange={(e) => setServerUrl(e.target.value)}
                  placeholder="https://your-domain.com"
                />
                <button type="button" className="btn" onClick={handleTest}>
                  {t(lang, "测试", "Test", "確認")}
                </button>
              </div>
            </div>
            <div className="field">
              <label>{t(lang, "账本 ID (Vault ID)", "Vault ID", "台帳 ID")}</label>
              <input
                className="input"
                value={vaultId}
                onChange={(e) => setVaultId(e.target.value)}
                placeholder="my-ledger"
              />
            </div>
            <div className="field">
              <label>{t(lang, "访问令牌 (Sync Token)", "Sync Access Token", "アクセストークン")}</label>
              <input
                className="input"
                type="password"
                value={syncToken}
                onChange={(e) => setSyncToken(e.target.value)}
                placeholder={t(lang, "用于服务器鉴权", "Used to authorize server sync", "サーバー認証用")}
              />
            </div>
            <div className="field">
              <label>{t(lang, "端到端加密口令 (Passphrase)", "E2EE Passphrase", "暗号化パスコード")}</label>
              <input
                className="input"
                type="password"
                value={passphrase}
                onChange={(e) => setPassphrase(e.target.value)}
                placeholder={t(lang, "与 Android 加密备份一致，不会发送给服务器", "Same as Android vault/sync passphrase", "Android と同じパスコード")}
              />
            </div>
            <label style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, color: "var(--muted)", cursor: "pointer" }}>
              <input type="checkbox" checked={createNew} onChange={(e) => setCreateNew(e.target.checked)} />
              <span>{t(lang, "首次使用该账本 ID：在云端创建空白加密账本", "First time with this ID: initialize new empty cloud vault", "新規台帳 ID としてクラウドに作成")}</span>
            </label>

            <button className="btn btn-primary" type="submit" disabled={busy} style={{ padding: "12px 18px", marginTop: 4 }}>
              {createNew ? <PlusCircle size={16} /> : <Lock size={16} />}
              {busy
                ? t(lang, "正在本地 PBKDF2 派生密钥…", "Deriving key locally…", "鍵を導出中…")
                : createNew
                  ? t(lang, "创建并加密上传", "Create & Encrypt", "作成して暗号化アップロード")
                  : t(lang, "拉取并在浏览器解密", "Pull & Decrypt", "取得してブラウザ復号")}
            </button>
          </form>
        ) : (
          <form onSubmit={handleFileDecrypt} style={{ display: "flex", flexDirection: "column", gap: 12 }}>
            <div className="field">
              <label>{t(lang, "选择知账导出文件 (.json)", "Select ZhiZhang backup (.json)", "バックアップ (.json) を選択")}</label>
              <input
                className="input"
                type="file"
                accept=".json,application/json"
                onChange={(e) => handleFilePick(e.target.files?.[0])}
              />
            </div>
            {pendingJson && (
              <>
                <div className="field">
                  <label>{t(lang, "备份加密口令", "Backup Passphrase", "バックアップパスコード")}</label>
                  <input
                    className="input"
                    type="password"
                    value={passphrase}
                    onChange={(e) => setPassphrase(e.target.value)}
                  />
                </div>
                <button className="btn btn-primary" type="submit" disabled={busy}>
                  <Lock size={16} />
                  {t(lang, "解密打开账本", "Decrypt & Open", "復号して開く")}
                </button>
              </>
            )}
          </form>
        )}

        {status && <div className="badge badge-ok" style={{ borderRadius: 12, padding: "8px 12px" }}>{status}</div>}
        {error && <div className="badge" style={{ borderRadius: 12, padding: "8px 12px", background: "rgba(217,48,37,0.12)", color: "var(--danger)" }}>{error}</div>}
      </div>
    </div>
  );
};

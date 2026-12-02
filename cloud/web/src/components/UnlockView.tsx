import React, { useState } from "react";
import { ArrowRight, Cloud, FileUp, KeyRound, Lock, PlusCircle, ShieldCheck, Smartphone, Sparkles } from "lucide-react";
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
  const [offerCreateOnMissing, setOfferCreateOnMissing] = useState(false);

  const isLocalHost =
    window.location.hostname === "127.0.0.1" || window.location.hostname === "localhost";
  const hasWebCrypto = Boolean(globalThis.crypto?.subtle);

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
      localStorage.setItem("zz_server_url", conn.serverUrl);
      localStorage.setItem("zz_vault_id", conn.vaultId);

      if (shouldCreate) {
        const freshBook = createEmptyBook();
        freshBook.settings.cloudSyncEnabled = true;
        freshBook.settings.cloudServerUrl = conn.serverUrl;
        freshBook.settings.cloudVaultId = conn.vaultId;
        const pushed = await pushCloudVault(conn, freshBook, null);
        if (pushed.conflict) {
          throw new Error(
            t(
              lang,
              "该账本 ID 已存在，请直接点击「解锁已有账本」。",
              "Vault already exists on server. Click 'Pull & Decrypt' instead.",
              "この台帳 ID は既に存在します。取得して復号してください。",
            ),
          );
        }
        onUnlock(freshBook, conn, pushed.record?.version ?? 1);
      } else {
        const { record, book } = await pullCloudVault(conn);
        onUnlock(book, conn, record.version);
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : "解锁失败";
      if (!shouldCreate && (msg.includes("not found") || msg.includes("404"))) {
        setOfferCreateOnMissing(true);
        setError(
          t(
            lang,
            `云端尚无账本「${conn.vaultId}」。如果是首次使用，请点击上方「立即新建」按钮初始化。`,
            `Vault "${conn.vaultId}" does not exist yet. Click "Create Vault" above to initialize it.`,
            `クラウド上に「${conn.vaultId}」が見つかりません。上の「新規作成」から初期化できます。`,
          ),
        );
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
    setServerUrl(demoConn.serverUrl);
    setVaultId(demoConn.vaultId);
    setSyncToken(demoConn.syncToken);
    setPassphrase(demoConn.passphrase);
    setCreateNew(false);
    await unlockWithParams(demoConn, false);
  };
  const handleTest = async () => {
    setError("");
    setStatus("");
    try {
      const h = await checkServerHealth(serverUrl);
      setStatus(
        t(
          lang,
          `节点在线（协议 ${h.protocol || "cx2-e2ee"}）`,
          `Node online (${h.protocol || "cx2-e2ee"})`,
          `接続確認（${h.protocol || "cx2-e2ee"}）`,
        ),
      );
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
    <div className="unlock-shell">
      <section className="unlock-showcase">
        <div className="hero-orb orb-a" />
        <div className="hero-orb orb-b" />
        <div className="hero-orb orb-c" />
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
            Zero-Knowledge E2EE · Protocol cx2
          </div>
          <h1 style={{ fontSize: "clamp(28px, 3vw, 38px)", lineHeight: 1.18, margin: "0 0 14px", letterSpacing: "-0.03em" }}>
            {t(
              lang,
              "手机自动记账，云端零知识密文直达浏览器",
              "Zero-Knowledge Ledger Sync across Android & Web",
              "スマホ自動記帳とゼロ知識クラウド同期",
            )}
          </h1>
          <p style={{ fontSize: 14.5, lineHeight: 1.65, color: "rgba(226,232,240,0.84)", margin: 0 }}>
            {t(
              lang,
              "每一笔账单在端侧通过 PBKDF2-SHA256 (210,000 次) + AES-256-GCM 本地封装为 cx2 密文；自托管云服务器只见盲文密块与版本号，解密只发生在你的浏览器内存中。",
              "Your ledger is encrypted locally with PBKDF2-SHA256 (210k iterations) + AES-256-GCM before ever touching your self-hosted cloud server.",
              "すべての明細は端末内で AES-256-GCM 暗号化されてから送信され、復号はブラウザ内のみで完結します。",
            )}
          </p>
          <div className="showcase-floating-pills">
            <span className="float-pill">☕ 瑞幸咖啡 · -¥16.90</span>
            <span className="float-pill">🚇 港铁八达通 · -HK$34.00</span>
            <span className="float-pill">💼 薪资入账 · +¥18,500</span>
          </div>
        </div>

        <div style={{ position: "relative", display: "grid", gridTemplateColumns: "1fr 1fr", gap: 12, maxWidth: 500 }}>
          <div className="showcase-card">
            <div style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, fontWeight: 700, marginBottom: 6 }}>
              <Smartphone size={15} color="#5eead4" />
              Android ↔ Web 双向合并
            </div>
            <div style={{ fontSize: 12, color: "rgba(226,232,240,0.72)", lineHeight: 1.5 }}>
              支持微信/支付宝/银行卡抓单与 Web 端记账、预算、多币种自动并集去重。
            </div>
          </div>
          <div className="showcase-card">
            <div style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, fontWeight: 700, marginBottom: 6 }}>
              <KeyRound size={15} color="#93c5fd" />
              12 版历史密文快照
            </div>
            <div style={{ fontSize: 12, color: "rgba(226,232,240,0.72)", lineHeight: 1.5 }}>
              每次加密推送均自动保留版本轨迹，随时可回滚校验或导出 .json。
            </div>
          </div>
        </div>
      </section>

      <section className="unlock-panel">
        <div className="unlock-form-card">
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 10 }}>
            <div>
              <h2 style={{ margin: 0, fontSize: 20, fontWeight: 800, letterSpacing: "-0.02em" }}>
                {t(lang, "解锁云端账本", "Unlock Cloud Vault", "ボールトを解除")}
              </h2>
              <div style={{ fontSize: 12.5, color: "var(--muted)", marginTop: 3 }}>
                {t(lang, "连接自托管同步节点或本地加密备份", "Connect self-hosted node or open .json", "同期サーバー接続またはファイル復元")}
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
              当前浏览器未启用 WebCrypto：若你在本机访问，请使用{" "}
              <strong className="mono">http://127.0.0.1:8787</strong> 或{" "}
              <strong className="mono">http://localhost:8787</strong>；公网请通过 HTTPS 域名访问。
            </div>
          )}

          <div className="tabs-pill">
            <button type="button" className={`tab-pill ${mode === "cloud" ? "active" : ""}`} onClick={() => setMode("cloud")}>
              <Cloud size={14} style={{ verticalAlign: "-2px", marginRight: 6 }} />
              {t(lang, "云端密文连接", "Cloud Sync", "クラウド連携")}
            </button>
            <button type="button" className={`tab-pill ${mode === "file" ? "active" : ""}`} onClick={() => setMode("file")}>
              <FileUp size={14} style={{ verticalAlign: "-2px", marginRight: 6 }} />
              {t(lang, "本地备份打开", "Local File", "ローカル復元")}
            </button>
          </div>

          {mode === "cloud" ? (
            <form onSubmit={handleCloudSubmit} style={{ display: "flex", flexDirection: "column", gap: 12 }}>
              <div className="field">
                <label>{t(lang, "云端服务地址", "Server URL", "サーバー URL")}</label>
                <div style={{ display: "flex", gap: 8 }}>
                  <input
                    className="input mono"
                    value={serverUrl}
                    onChange={(e) => setServerUrl(e.target.value)}
                    placeholder="https://your-domain.com"
                  />
                  <button type="button" className="btn" onClick={handleTest}>
                    {t(lang, "测速连接", "Test", "接続確認")}
                  </button>
                </div>
              </div>

              <div className="grid-2" style={{ gap: 10 }}>
                <div className="field">
                  <label>{t(lang, "账本 ID", "Vault ID", "台帳 ID")}</label>
                  <input
                    className="input mono"
                    value={vaultId}
                    onChange={(e) => setVaultId(e.target.value)}
                    placeholder="my-ledger"
                  />
                </div>
                <div className="field">
                  <label>{t(lang, "访问令牌 (Token)", "Sync Token", "アクセストークン")}</label>
                  <input
                    className="input"
                    type="password"
                    value={syncToken}
                    onChange={(e) => setSyncToken(e.target.value)}
                    placeholder="••••••"
                  />
                </div>
              </div>

              <div className="field">
                <label>{t(lang, "端到端加密口令 (不上传服务器)", "E2EE Passphrase (client-only)", "暗号化パスコード")}</label>
                <input
                  className="input"
                  type="password"
                  value={passphrase}
                  onChange={(e) => setPassphrase(e.target.value)}
                  placeholder={t(lang, "输入加密口令以在浏览器本地解密", "Enter passphrase to decrypt locally", "復号パスコードを入力")}
                />
              </div>

              <label style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 12.5, color: "var(--muted)", cursor: "pointer" }}>
                <input type="checkbox" checked={createNew} onChange={(e) => setCreateNew(e.target.checked)} />
                <span>{t(lang, "首次使用该账本 ID：初始化云端空白加密保险库", "First time: initialize empty cloud vault", "新規作成してアップロード")}</span>
              </label>

              <button className="btn btn-primary" type="submit" disabled={busy} style={{ padding: "12px 16px", marginTop: 4, width: "100%" }}>
                {createNew ? <PlusCircle size={16} /> : <Lock size={16} />}
                <span>
                  {busy
                    ? t(lang, "正在本地 PBKDF2 派生密钥…", "Deriving AES-256 key…", "鍵導出中…")
                    : createNew
                      ? t(lang, "创建并加密上传", "Create & Encrypt", "作成して暗号化")
                      : t(lang, "拉取并在浏览器本地解密", "Pull & Decrypt Locally", "取得して復号")}
                </span>
                {!busy && !createNew && <ArrowRight size={15} />}
              </button>

              {offerCreateOnMissing && (
                <button
                  type="button"
                  className="btn btn-soft"
                  disabled={busy}
                  onClick={() =>
                    unlockWithParams(
                      {
                        serverUrl: serverUrl.trim() || window.location.origin,
                        vaultId: vaultId.trim(),
                        syncToken: syncToken.trim(),
                        passphrase,
                      },
                      true,
                    )
                  }
                  style={{ width: "100%", padding: "10px 14px" }}
                >
                  <PlusCircle size={15} />
                  {t(lang, `立即新建「${vaultId.trim()}」云端加密账本`, `Create Vault "${vaultId.trim()}" Now`, `「${vaultId.trim()}」を新規作成`)}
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
                  {t(lang, "一键进入本地演示账本 (demo-ledger)", "Try Local Demo Vault (demo-ledger)", "デモ台帳でプレビュー (demo-ledger)")}
                </button>
              )}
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
                  <button className="btn btn-primary" type="submit" disabled={busy} style={{ width: "100%", padding: "12px 16px" }}>
                    <Sparkles size={16} />
                    {t(lang, "本地解密并进入工作台", "Decrypt & Open", "復号して開く")}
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

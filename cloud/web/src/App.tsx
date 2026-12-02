import React, { useEffect, useMemo, useState } from "react";
import {
  BarChart3,
  Cloud,
  CloudDownload,
  CloudUpload,
  Download,
  Eye,
  EyeOff,
  Home,
  List,
  Lock,
  Moon,
  Plus,
  RefreshCw,
  Search,
  Sun,
  Target,
  Trash2,
} from "lucide-react";
import {
  allCategories,
  categoryById,
  CURRENCIES,
  entryAmountInCny,
  formatMoney,
  MOODS,
  type CustomCategory,
  type EntryType,
  type LedgerBook,
  type LedgerEntry,
} from "./types/ledger";
import {
  listVaultHistory,
  mergeLedgerBooks,
  pullCloudVault,
  pushCloudVault,
  restoreVaultSnapshot,
  type CloudSnapshotMeta,
  type SyncConnection,
} from "./lib/syncApi";
import { buildEncryptedBackupEnvelope } from "./lib/vaultCipher";
import { categoryLabel, t, type WebLang } from "./lib/i18n";
import { UnlockView } from "./components/UnlockView";
import { EntryModal } from "./components/EntryModal";

type TabKey = "overview" | "entries" | "plan" | "insights" | "sync";

function monthKeyOf(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return new Date().toISOString().slice(0, 7);
  const m = String(d.getMonth() + 1).padStart(2, "0");
  return `${d.getFullYear()}-${m}`;
}

export const App: React.FC = () => {
  const [book, setBook] = useState<LedgerBook | null>(null);
  const [conn, setConn] = useState<SyncConnection | null>(null);
  const [cloudVersion, setCloudVersion] = useState<number | null>(null);
  const [tab, setTab] = useState<TabKey>("overview");
  const [lang, setLang] = useState<WebLang>(() => (localStorage.getItem("zz_lang") as WebLang) || "zh");
  const [dark, setDark] = useState(() => localStorage.getItem("zz_theme") === "dark");
  const [masked, setMasked] = useState(false);
  const [selectedMonth, setSelectedMonth] = useState(() => new Date().toISOString().slice(0, 7));
  const [editingEntry, setEditingEntry] = useState<LedgerEntry | null | "new">(null);

  // Filters
  const [search, setSearch] = useState("");
  const [typeFilter, setTypeFilter] = useState<"all" | EntryType>("all");
  const [catFilter, setCatFilter] = useState("all");

  // Sync & toast
  const [syncBusy, setSyncBusy] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [snapshots, setSnapshots] = useState<CloudSnapshotMeta[]>([]);
  const [toast, setToast] = useState<{ msg: string; err?: boolean } | null>(null);

  // Plan quick forms
  const [newBudgetName, setNewBudgetName] = useState("");
  const [newBudgetLimit, setNewBudgetLimit] = useState("");
  const [newBudgetCat, setNewBudgetCat] = useState("food");
  const [newCustomCatName, setNewCustomCatName] = useState("");
  const [newCustomCatEmoji, setNewCustomCatEmoji] = useState("🧋");

  useEffect(() => {
    document.documentElement.setAttribute("data-theme", dark ? "dark" : "light");
    localStorage.setItem("zz_theme", dark ? "dark" : "light");
  }, [dark]);

  useEffect(() => {
    localStorage.setItem("zz_lang", lang);
  }, [lang]);

  const notify = (msg: string, err = false) => {
    setToast({ msg, err });
    setTimeout(() => setToast(null), 3500);
  };

  const updateBookState = (updater: (prev: LedgerBook) => LedgerBook) => {
    setBook((prev) => {
      if (!prev) return prev;
      setDirty(true);
      return { ...updater(prev), updatedAt: new Date().toISOString() };
    });
  };

  const monthEntries = useMemo(() => {
    if (!book) return [];
    return book.entries
      .filter((e) => monthKeyOf(e.occurredAt) === selectedMonth)
      .sort((a, b) => (Date.parse(b.occurredAt) || 0) - (Date.parse(a.occurredAt) || 0));
  }, [book, selectedMonth]);

  const stats = useMemo(() => {
    if (!book) {
      return { expense: 0, income: 0, net: 0, overallLimit: 0, catTotals: [], dailySeries: [] as Array<{ day: string; amt: number }> };
    }
    let expense = 0;
    let income = 0;
    const catMap = new Map<string, number>();
    const dayMap = new Map<string, number>();

    for (const e of monthEntries) {
      const cny = entryAmountInCny(e, book.settings);
      if (e.type === "expense") {
        expense += cny;
        catMap.set(e.categoryId, (catMap.get(e.categoryId) || 0) + cny);
        const day = e.occurredAt.slice(8, 10);
        dayMap.set(day, (dayMap.get(day) || 0) + cny);
      } else if (e.type === "income") {
        income += cny;
      }
    }

    const overallLimit =
      book.budgets.find((b) => b.isOverall)?.limitAmount ||
      book.budgets.reduce((s, b) => s + b.limitAmount, 0);

    const catTotals = Array.from(catMap.entries())
      .map(([id, total]) => ({
        cat: categoryById(id, book.settings),
        total,
      }))
      .sort((a, b) => b.total - a.total);

    const dailySeries = Array.from(dayMap.entries())
      .map(([day, amt]) => ({ day, amt }))
      .sort((a, b) => a.day.localeCompare(b.day))
      .slice(-14);

    return { expense, income, net: income - expense, overallLimit, catTotals, dailySeries };
  }, [book, monthEntries]);

  const filteredEntries = useMemo(() => {
    if (!book) return [];
    const q = search.trim().toLowerCase();
    return book.entries
      .filter((e) => {
        if (selectedMonth && monthKeyOf(e.occurredAt) !== selectedMonth) return false;
        if (typeFilter !== "all" && e.type !== typeFilter) return false;
        if (catFilter !== "all" && e.categoryId !== catFilter) return false;
        if (q) {
          const hay = `${e.title} ${e.merchant} ${e.note || ""} ${(e.tags || []).join(" ")}`.toLowerCase();
          if (!hay.includes(q)) return false;
        }
        return true;
      })
      .sort((a, b) => (Date.parse(b.occurredAt) || 0) - (Date.parse(a.occurredAt) || 0));
  }, [book, selectedMonth, typeFilter, catFilter, search]);

  const handleSaveEntry = (entry: LedgerEntry) => {
    updateBookState((prev) => {
      const exists = prev.entries.some((x) => x.id === entry.id);
      return {
        ...prev,
        entries: exists
          ? prev.entries.map((x) => (x.id === entry.id ? entry : x))
          : [entry, ...prev.entries],
      };
    });
    setEditingEntry(null);
    notify(t(lang, "已保存流水记录（记得同步到云端）", "Saved entry", "明細を保存しました"));
  };

  const handleDeleteEntry = (id: string) => {
    updateBookState((prev) => ({
      ...prev,
      entries: prev.entries.filter((x) => x.id !== id),
    }));
    notify(t(lang, "已删除记录", "Deleted entry", "削除しました"));
  };

  const handleSyncMergeAndPush = async () => {
    if (!conn || !book) return;
    setSyncBusy(true);
    try {
      const pushRes = await pushCloudVault(conn, book, cloudVersion);
      if (pushRes.conflict) {
        const remote = await pullCloudVault(conn);
        const merged = mergeLedgerBooks(book, remote.book);
        const retry = await pushCloudVault(conn, merged, remote.record.version);
        if (retry.record) {
          setBook(merged);
          setCloudVersion(retry.record.version);
          setDirty(false);
          notify(t(lang, `检测到云端更新，已自动双向合并并推送至 v${retry.record.version}`, `Merged & pushed v${retry.record.version}`, `競合をマージして v${retry.record.version} に同期しました`));
        }
      } else if (pushRes.record) {
        setCloudVersion(pushRes.record.version);
        setDirty(false);
        notify(t(lang, `已端到端加密同步至云端 v${pushRes.record.version}`, `Synced E2EE v${pushRes.record.version}`, `クラウド v${pushRes.record.version} と同期完了`));
      }
      const hist = await listVaultHistory(conn);
      setSnapshots(hist.snapshots);
    } catch (e) {
      notify(e instanceof Error ? e.message : "同步失败", true);
    } finally {
      setSyncBusy(false);
    }
  };

  const handlePullLatest = async () => {
    if (!conn) return;
    setSyncBusy(true);
    try {
      const { record, book: remoteBook } = await pullCloudVault(conn);
      setBook((prev) => (prev && dirty ? mergeLedgerBooks(prev, remoteBook) : remoteBook));
      setCloudVersion(record.version);
      setDirty(false);
      const hist = await listVaultHistory(conn);
      setSnapshots(hist.snapshots);
      notify(t(lang, `已从云端解密拉取 v${record.version}`, `Pulled & decrypted v${record.version}`, `クラウド v${record.version} を復号取得しました`));
    } catch (e) {
      notify(e instanceof Error ? e.message : "拉取失败", true);
    } finally {
      setSyncBusy(false);
    }
  };

  const handleRestoreSnapshot = async (version: number) => {
    if (!conn) return;
    setSyncBusy(true);
    try {
      const { book: restored } = await restoreVaultSnapshot(conn, version);
      setBook(restored);
      setDirty(true);
      notify(t(lang, `已回滚预览历史版本 v${version}，点击推送即保存`, `Loaded snapshot v${version}. Push to save.`, `v${version} を読み込みました。プッシュで確定します。`));
    } catch (e) {
      notify(e instanceof Error ? e.message : "恢复失败", true);
    } finally {
      setSyncBusy(false);
    }
  };

  const handleExportEncryptedFile = async () => {
    if (!book) return;
    const pass = conn?.passphrase || window.prompt(t(lang, "输入导出加密口令", "Enter backup passphrase", "バックアップ暗号化パスコード")) || "";
    if (pass.length < 4) return;
    const env = await buildEncryptedBackupEnvelope(book, pass);
    const blob = new Blob([JSON.stringify(env, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `zhizhang_web_backup_${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const handleExportCsv = () => {
    if (!book) return;
    const header = "date,type,category,title,merchant,amount,currency,note\n";
    const rows = filteredEntries
      .map((e) => {
        const cat = categoryById(e.categoryId, book.settings).name;
        const esc = (v = "") => `"${String(v).replace(/"/g, '""')}"`;
        return [e.occurredAt, e.type, esc(cat), esc(e.title), esc(e.merchant), e.amount, e.currency, esc(e.note || "")].join(",");
      })
      .join("\n");
    const blob = new Blob(["\ufeff" + header + rows], { type: "text/csv;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `zhizhang_${selectedMonth || "all"}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  };

  if (!book) {
    return (
      <UnlockView
        lang={lang}
        onChangeLang={setLang}
        onUnlock={(unlocked, syncConn, ver) => {
          setBook(unlocked);
          setConn(syncConn);
          setCloudVersion(ver);
          setDirty(false);
          if (syncConn) {
            listVaultHistory(syncConn).then((h) => setSnapshots(h.snapshots)).catch(() => {});
          }
        }}
      />
    );
  }

  const navItems: Array<{ key: TabKey; label: string; icon: React.ReactNode }> = [
    { key: "overview", label: t(lang, "总览", "Overview", "概要"), icon: <Home size={18} /> },
    { key: "entries", label: t(lang, "流水", "Ledger", "明細"), icon: <List size={18} /> },
    { key: "plan", label: t(lang, "规划", "Plan", "予算"), icon: <Target size={18} /> },
    { key: "insights", label: t(lang, "洞察", "Insights", "分析"), icon: <BarChart3 size={18} /> },
    { key: "sync", label: t(lang, "云端", "Cloud", "同期"), icon: <Cloud size={18} /> },
  ];

  const budgetPct = stats.overallLimit > 0 ? Math.min(100, Math.round((stats.expense / stats.overallLimit) * 100)) : 0;

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand-row">
          <img src="/zhizhang.svg" alt="知账" />
          <div>
            <div className="brand-title">{t(lang, "知账 ZhiZhang", "ZhiZhang", "知帳")}</div>
            <div className="brand-sub">
              {conn ? `Cloud v${cloudVersion ?? "-"} · E2EE` : t(lang, "本地备份模式", "Local File Mode", "ローカルモード")}
            </div>
          </div>
        </div>

        {navItems.map((n) => (
          <button key={n.key} className={`nav-btn ${tab === n.key ? "active" : ""}`} onClick={() => setTab(n.key)}>
            {n.icon}
            <span>{n.label}</span>
          </button>
        ))}

        <div className="sidebar-footer">
          {conn && (
            <button className="btn btn-soft" onClick={handleSyncMergeAndPush} disabled={syncBusy}>
              <RefreshCw size={15} />
              {dirty ? t(lang, "推送本地修改*", "Push Changes*", "変更をプッシュ*") : t(lang, "双向同步云端", "Sync Cloud", "クラウド同期")}
            </button>
          )}
          <button className="btn" onClick={() => setDark((d) => !d)}>
            {dark ? <Sun size={15} /> : <Moon size={15} />}
            {dark ? t(lang, "浅色外观", "Light Theme", "ライト") : t(lang, "深色外观", "Dark Theme", "ダーク")}
          </button>
          <button
            className="btn"
            onClick={() => {
              setBook(null);
              setConn(null);
              setCloudVersion(null);
            }}
          >
            <Lock size={15} />
            {t(lang, "锁定退出", "Lock Vault", "ロック")}
          </button>
        </div>
      </aside>

      <main className="main-area">
        <div className="topbar">
          <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
            <input
              className="input"
              type="month"
              style={{ width: "auto" }}
              value={selectedMonth}
              onChange={(e) => setSelectedMonth(e.target.value)}
            />
            {dirty && (
              <span className="badge badge-warn">{t(lang, "有未推送更改", "Unsynced edits", "未同期の変更あり")}</span>
            )}
          </div>
          <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
            <button className="btn" onClick={() => setMasked((m) => !m)} title="Hide/Show">
              {masked ? <EyeOff size={15} /> : <Eye size={15} />}
              {masked ? t(lang, "已隐藏金额", "Masked", "非表示") : t(lang, "显示金额", "Visible", "表示")}
            </button>
            <select
              className="select"
              style={{ width: "auto" }}
              value={lang}
              onChange={(e) => setLang(e.target.value as WebLang)}
            >
              <option value="zh">简体中文</option>
              <option value="en">English</option>
              <option value="ja">日本語</option>
            </select>
            <button className="btn btn-primary" onClick={() => setEditingEntry("new")}>
              <Plus size={16} />
              {t(lang, "记一笔", "Add Entry", "記録")}
            </button>
          </div>
        </div>

        {tab === "overview" && (
          <>
            <section className="aurora-hero">
              <div className="aurora-orb" style={{ width: 220, height: 220, top: -60, right: -30, background: "#7de0d2" }} />
              <div className="aurora-orb" style={{ width: 180, height: 180, bottom: -70, left: "28%", background: "#6ba5ff" }} />

              <div className="hero-top">
                <div>
                  <div style={{ fontSize: 13, opacity: 0.88 }}>
                    {selectedMonth} · {t(lang, "本月总支出 (CNY 折算)", "Monthly Expense", "今月の支出")}
                  </div>
                  <div className="hero-amount">{formatMoney(stats.expense, "CNY", masked)}</div>
                  <div style={{ fontSize: 13, opacity: 0.88 }}>
                    {monthEntries.length} {t(lang, "笔记录", "entries", "件")} · {book.settings.userName || "知账用户"}
                  </div>
                </div>
                <span className="badge" style={{ background: "rgba(255,255,255,0.18)", color: "#fff" }}>
                  <Cloud size={13} />
                  {conn ? `E2EE v${cloudVersion ?? "-"}` : "Offline JSON"}
                </span>
              </div>

              <div className="hero-metrics">
                <div className="hero-chip">
                  <div className="hero-chip-label">{t(lang, "本月收入", "Income", "収入")}</div>
                  <div className="hero-chip-value">{formatMoney(stats.income, "CNY", masked)}</div>
                </div>
                <div className="hero-chip">
                  <div className="hero-chip-label">{t(lang, "月度净结余", "Net Balance", "収支差額")}</div>
                  <div className="hero-chip-value">{formatMoney(stats.net, "CNY", masked)}</div>
                </div>
                <div className="hero-chip">
                  <div className="hero-chip-label">{t(lang, "预算占用", "Budget Used", "予算消化")}</div>
                  <div className="hero-chip-value">
                    {stats.overallLimit > 0 ? `${budgetPct}%` : t(lang, "未设预算", "No Budget", "未設定")}
                  </div>
                </div>
              </div>
            </section>

            <div className="grid-2">
              <div className="card">
                <div className="card-title">
                  <span>{t(lang, "分类支出排行", "Top Categories", "カテゴリ別支出")}</span>
                  <span className="badge">{stats.catTotals.length}</span>
                </div>
                <div style={{ display: "flex", flexDirection: "column", gap: 12 }}>
                  {stats.catTotals.slice(0, 6).map(({ cat, total }) => {
                    const pct = stats.expense > 0 ? Math.round((total / stats.expense) * 100) : 0;
                    return (
                      <div key={cat.id}>
                        <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13.5, marginBottom: 5 }}>
                          <span>
                            {cat.emoji} {categoryLabel(lang, cat.id, cat.name)}
                          </span>
                          <strong>
                            {formatMoney(total, "CNY", masked)} ({pct}%)
                          </strong>
                        </div>
                        <div className="progress-track">
                          <div className="progress-fill" style={{ width: `${pct}%`, background: cat.color }} />
                        </div>
                      </div>
                    );
                  })}
                  {stats.catTotals.length === 0 && (
                    <div style={{ color: "var(--muted)", fontSize: 13.5 }}>
                      {t(lang, "本月暂无支出记录。", "No expenses this month.", "今月の支出はまだありません。")}
                    </div>
                  )}
                </div>
              </div>

              <div className="card">
                <div className="card-title">
                  <span>{t(lang, "近期日支出趋势", "Daily Spend Trend", "日別支出推移")}</span>
                  <span className="badge">{selectedMonth}</span>
                </div>
                {stats.dailySeries.length > 0 ? (
                  <div style={{ display: "flex", alignItems: "flex-end", gap: 8, height: 170, paddingTop: 12 }}>
                    {(() => {
                      const maxVal = Math.max(...stats.dailySeries.map((d) => d.amt), 1);
                      return stats.dailySeries.map((d) => (
                        <div
                          key={d.day}
                          style={{ flex: 1, display: "flex", flexDirection: "column", alignItems: "center", gap: 6, height: "100%" }}
                          title={`${d.day}日: ${formatMoney(d.amt, "CNY", masked)}`}
                        >
                          <div style={{ flex: 1, width: "100%", display: "flex", alignItems: "flex-end" }}>
                            <div
                              style={{
                                width: "100%",
                                borderRadius: "8px 8px 4px 4px",
                                height: `${Math.max(8, Math.round((d.amt / maxVal) * 100))}%`,
                                background: "linear-gradient(180deg, var(--teal), var(--primary))",
                              }}
                            />
                          </div>
                          <span style={{ fontSize: 11, color: "var(--muted)" }}>{d.day}</span>
                        </div>
                      ));
                    })()}
                  </div>
                ) : (
                  <div style={{ color: "var(--muted)", fontSize: 13.5 }}>
                    {t(lang, "暂无趋势数据", "No trend data yet", "データなし")}
                  </div>
                )}
              </div>
            </div>

            <div className="card" style={{ marginTop: 18 }}>
              <div className="card-title">
                <span>{t(lang, "最近流水", "Recent Entries", "最近の明細")}</span>
                <button className="btn btn-soft" onClick={() => setTab("entries")}>
                  {t(lang, "查看全部", "See All", "すべて表示")}
                </button>
              </div>
              <div className="entry-list">
                {monthEntries.slice(0, 8).map((e) => {
                  const cat = categoryById(e.categoryId, book.settings);
                  return (
                    <div key={e.id} className="entry-row" onClick={() => setEditingEntry(e)}>
                      <div className="entry-left">
                        <div className="cat-bubble" style={{ background: `${cat.color}22` }}>
                          {cat.emoji}
                        </div>
                        <div style={{ minWidth: 0 }}>
                          <div className="entry-title">{e.title || e.merchant || categoryLabel(lang, cat.id, cat.name)}</div>
                          <div className="entry-sub">
                            {e.occurredAt.slice(0, 16).replace("T", " ")} {e.merchant ? `· ${e.merchant}` : ""}
                          </div>
                        </div>
                      </div>
                      <div
                        className="entry-amt"
                        style={{ color: e.type === "income" ? "var(--income)" : e.type === "expense" ? "var(--text)" : "var(--primary)" }}
                      >
                        {e.type === "income" ? "+" : e.type === "expense" ? "-" : ""}
                        {formatMoney(e.amount, e.currency, masked)}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          </>
        )}

        {tab === "entries" && (
          <div className="card">
            <div className="card-title">
              <span>
                {t(lang, "账本流水明细", "Transactions", "明細一覧")} ({filteredEntries.length})
              </span>
              <button className="btn" onClick={handleExportCsv}>
                <Download size={14} />
                {t(lang, "导出 CSV", "Export CSV", "CSV 出力")}
              </button>
            </div>

            <div className="grid-3" style={{ marginBottom: 16 }}>
              <div style={{ position: "relative" }}>
                <Search size={15} style={{ position: "absolute", left: 12, top: 13, color: "var(--muted)" }} />
                <input
                  className="input"
                  style={{ paddingLeft: 34 }}
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                  placeholder={t(lang, "搜索商户、标题、标签…", "Search merchant, title, tag…", "検索…")}
                />
              </div>
              <select className="select" value={typeFilter} onChange={(e) => setTypeFilter(e.target.value as "all" | EntryType)}>
                <option value="all">{t(lang, "全部类型", "All Types", "すべて")}</option>
                <option value="expense">{t(lang, "仅支出", "Expense", "支出")}</option>
                <option value="income">{t(lang, "仅收入", "Income", "収入")}</option>
                <option value="transfer">{t(lang, "仅转账", "Transfer", "振替")}</option>
              </select>
              <select className="select" value={catFilter} onChange={(e) => setCatFilter(e.target.value)}>
                <option value="all">{t(lang, "全部分类", "All Categories", "全カテゴリ")}</option>
                {allCategories(book.settings).map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.emoji} {categoryLabel(lang, c.id, c.name)}
                  </option>
                ))}
              </select>
            </div>

            <div className="entry-list">
              {filteredEntries.map((e) => {
                const cat = categoryById(e.categoryId, book.settings);
                return (
                  <div key={e.id} className="entry-row" onClick={() => setEditingEntry(e)}>
                    <div className="entry-left">
                      <div className="cat-bubble" style={{ background: `${cat.color}22` }}>
                        {cat.emoji}
                      </div>
                      <div style={{ minWidth: 0 }}>
                        <div className="entry-title">{e.title || e.merchant || categoryLabel(lang, cat.id, cat.name)}</div>
                        <div className="entry-sub">
                          {e.occurredAt.slice(0, 16).replace("T", " ")} · {categoryLabel(lang, cat.id, cat.name)}
                          {e.merchant ? ` · ${e.merchant}` : ""}
                          {e.sourceLabel ? ` · ${e.sourceLabel}` : ""}
                        </div>
                      </div>
                    </div>
                    <div className="entry-amt" style={{ color: e.type === "income" ? "var(--income)" : "var(--text)" }}>
                      {e.type === "income" ? "+" : e.type === "expense" ? "-" : ""}
                      {formatMoney(e.amount, e.currency, masked)}
                    </div>
                  </div>
                );
              })}
              {filteredEntries.length === 0 && (
                <div style={{ textAlign: "center", padding: 32, color: "var(--muted)" }}>
                  {t(lang, "没有匹配的记录", "No matching entries", "一致する明細がありません")}
                </div>
              )}
            </div>
          </div>
        )}

        {tab === "plan" && (
          <div className="grid-2">
            <div className="card">
              <div className="card-title">{t(lang, "月度预算包", "Budgets", "予算")}</div>
              <div style={{ display: "flex", gap: 8, marginBottom: 14 }}>
                <select className="select" value={newBudgetCat} onChange={(e) => setNewBudgetCat(e.target.value)}>
                  {allCategories(book.settings)
                    .filter((c) => c.type === "expense")
                    .map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.emoji} {c.name}
                      </option>
                    ))}
                </select>
                <input
                  className="input"
                  value={newBudgetName}
                  onChange={(e) => setNewBudgetName(e.target.value)}
                  placeholder={t(lang, "预算名", "Name", "名前")}
                />
                <input
                  className="input"
                  type="number"
                  value={newBudgetLimit}
                  onChange={(e) => setNewBudgetLimit(e.target.value)}
                  placeholder="¥"
                />
                <button
                  className="btn btn-primary"
                  onClick={() => {
                    const lim = Number(newBudgetLimit);
                    if (!Number.isFinite(lim) || lim <= 0) return;
                    updateBookState((prev) => ({
                      ...prev,
                      budgets: [
                        ...prev.budgets,
                        {
                          id: crypto.randomUUID(),
                          categoryId: newBudgetCat,
                          name: newBudgetName.trim() || categoryById(newBudgetCat, prev.settings).name,
                          limitAmount: lim,
                          isOverall: false,
                        },
                      ],
                    }));
                    setNewBudgetName("");
                    setNewBudgetLimit("");
                  }}
                >
                  <Plus size={15} />
                </button>
              </div>
              <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                {book.budgets.map((b) => {
                  const spent = b.isOverall
                    ? stats.expense
                    : monthEntries
                        .filter((e) => e.type === "expense" && e.categoryId === b.categoryId)
                        .reduce((s, e) => s + entryAmountInCny(e, book.settings), 0);
                  const pct = b.limitAmount > 0 ? Math.min(100, Math.round((spent / b.limitAmount) * 100)) : 0;
                  return (
                    <div key={b.id} className="entry-row" style={{ flexDirection: "column", alignItems: "stretch" }}>
                      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
                        <strong>{b.name}</strong>
                        <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
                          <span>
                            {formatMoney(spent, "CNY", masked)} / {formatMoney(b.limitAmount, "CNY", masked)}
                          </span>
                          <button
                            className="btn"
                            style={{ padding: 5 }}
                            onClick={() =>
                              updateBookState((prev) => ({
                                ...prev,
                                budgets: prev.budgets.filter((x) => x.id !== b.id),
                              }))
                            }
                          >
                            <Trash2 size={14} />
                          </button>
                        </div>
                      </div>
                      <div className="progress-track">
                        <div
                          className="progress-fill"
                          style={{ width: `${pct}%`, background: pct > 90 ? "var(--danger)" : "var(--primary)" }}
                        />
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>

            <div className="card">
              <div className="card-title">{t(lang, "自定义收支分类 (与手机端同步)", "Custom Categories", "カスタムカテゴリ")}</div>
              <div style={{ display: "flex", gap: 8, marginBottom: 14 }}>
                <input
                  className="input"
                  style={{ width: 64, textAlign: "center" }}
                  value={newCustomCatEmoji}
                  onChange={(e) => setNewCustomCatEmoji(e.target.value)}
                />
                <input
                  className="input"
                  value={newCustomCatName}
                  onChange={(e) => setNewCustomCatName(e.target.value)}
                  placeholder={t(lang, "新分类名称（如：奶茶）", "New category name", "新規カテゴリ名")}
                />
                <button
                  className="btn btn-primary"
                  onClick={() => {
                    if (!newCustomCatName.trim()) return;
                    const created: CustomCategory = {
                      id: `custom_${crypto.randomUUID().slice(0, 8)}`,
                      name: newCustomCatName.trim(),
                      type: "expense",
                      emoji: newCustomCatEmoji.trim() || "🏷️",
                      colorHex: 0xff00897b,
                    };
                    updateBookState((prev) => ({
                      ...prev,
                      settings: {
                        ...prev.settings,
                        customCategories: [...(prev.settings.customCategories || []), created],
                      },
                    }));
                    setNewCustomCatName("");
                  }}
                >
                  <Plus size={15} />
                </button>
              </div>
              <div style={{ display: "flex", flexWrap: "wrap", gap: 8 }}>
                {(book.settings.customCategories || []).map((c) => (
                  <span key={c.id} className="badge" style={{ padding: "7px 12px" }}>
                    {c.emoji} {c.name}
                    <button
                      type="button"
                      style={{ border: 0, background: "transparent", cursor: "pointer", marginLeft: 4 }}
                      onClick={() =>
                        updateBookState((prev) => ({
                          ...prev,
                          settings: {
                            ...prev.settings,
                            customCategories: (prev.settings.customCategories || []).filter((x) => x.id !== c.id),
                          },
                        }))
                      }
                    >
                      ×
                    </button>
                  </span>
                ))}
              </div>

              <div className="card-title" style={{ marginTop: 22 }}>
                {t(lang, "周期订阅与储蓄目标", "Subscriptions & Goals", "定期・貯蓄目標")}
              </div>
              <div style={{ fontSize: 13.5, color: "var(--muted)" }}>
                {t(lang, "固定订阅", "Subscriptions", "サブスク")}: {book.subscriptions.length} ·{" "}
                {t(lang, "存钱目标", "Goals", "目標")}: {book.goals.length} ·{" "}
                {t(lang, "资产账户", "Accounts", "口座")}: {book.assetAccounts.length}
              </div>
            </div>
          </div>
        )}

        {tab === "insights" && (
          <div className="grid-2">
            <div className="card">
              <div className="card-title">{t(lang, "常用商户支出 Top 8", "Top Merchants", "よく使う店舗 Top 8")}</div>
              <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                {Object.entries(
                  monthEntries
                    .filter((e) => e.type === "expense")
                    .reduce<Record<string, number>>((acc, e) => {
                      const key = e.merchant || e.title || "其他";
                      acc[key] = (acc[key] || 0) + entryAmountInCny(e, book.settings);
                      return acc;
                    }, {}),
                )
                  .sort((a, b) => b[1] - a[1])
                  .slice(0, 8)
                  .map(([m, total]) => (
                    <div key={m} className="entry-row">
                      <span>{m}</span>
                      <strong>{formatMoney(total, "CNY", masked)}</strong>
                    </div>
                  ))}
              </div>
            </div>

            <div className="card">
              <div className="card-title">{t(lang, "多币种汇率与心情分布", "FX Rates & Moods", "為替レート・気分別")}</div>
              <div style={{ display: "flex", flexWrap: "wrap", gap: 8, marginBottom: 16 }}>
                {CURRENCIES.filter((c) => c.code !== "CNY").map((c) => {
                  const r = book.settings.currencyRates?.[c.code] || book.settings.autoCurrencyRates?.[c.code];
                  if (!r) return null;
                  return (
                    <span key={c.code} className="badge">
                      1 {c.code} ≈ ¥{r.toFixed(4)}
                    </span>
                  );
                })}
              </div>
              <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                {MOODS.map((m) => {
                  const sum = monthEntries
                    .filter((e) => e.type === "expense" && (e.mood || "none") === m.id)
                    .reduce((s, e) => s + entryAmountInCny(e, book.settings), 0);
                  if (sum <= 0) return null;
                  return (
                    <div key={m.id} className="entry-row">
                      <span>
                        {m.emoji} {m.label}
                      </span>
                      <strong>{formatMoney(sum, "CNY", masked)}</strong>
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        )}

        {tab === "sync" && (
          <div className="grid-2">
            <div className="card">
              <div className="card-title">{t(lang, "端到端加密云同步", "E2EE Cloud Sync", "クラウド暗号化同期")}</div>
              {conn ? (
                <div style={{ display: "flex", flexDirection: "column", gap: 12 }}>
                  <div style={{ fontSize: 13.5, color: "var(--muted)" }}>
                    <div>Server: {conn.serverUrl}</div>
                    <div>Vault ID: {conn.vaultId}</div>
                    <div>Cloud Version: v{cloudVersion ?? "-"}</div>
                  </div>
                  <div style={{ display: "flex", gap: 10, flexWrap: "wrap" }}>
                    <button className="btn btn-primary" onClick={handleSyncMergeAndPush} disabled={syncBusy}>
                      <CloudUpload size={15} />
                      {t(lang, "合并并加密推送", "Merge & Push", "マージしてプッシュ")}
                    </button>
                    <button className="btn btn-soft" onClick={handlePullLatest} disabled={syncBusy}>
                      <CloudDownload size={15} />
                      {t(lang, "从云端拉取最新", "Pull Latest", "最新を取得")}
                    </button>
                  </div>
                </div>
              ) : (
                <div style={{ fontSize: 13.5, color: "var(--muted)" }}>
                  {t(lang, "当前为本地备份打开模式。锁定后切换至「连接云端保险库」即可上云同步。", "Opened from local file. Lock & connect Cloud Vault to sync.", "ローカルファイルモードです。")}
                </div>
              )}

              <div className="card-title" style={{ marginTop: 22 }}>
                {t(lang, "跨端导出文件", "Export Backup", "ファイル書き出し")}
              </div>
              <div style={{ display: "flex", gap: 10, flexWrap: "wrap" }}>
                <button className="btn" onClick={handleExportEncryptedFile}>
                  <Download size={15} />
                  {t(lang, "导出 cx2 加密备份 (.json)", "Export cx2 Backup (.json)", "cx2 暗号化ファイルを保存")}
                </button>
                <button className="btn" onClick={handleExportCsv}>
                  <Download size={15} />
                  {t(lang, "导出当前筛选 CSV", "Export CSV", "CSV を保存")}
                </button>
              </div>
            </div>

            <div className="card">
              <div className="card-title">{t(lang, "云端密文历史快照 (最近 12 版)", "Cloud Snapshots", "クラウド履歴")}</div>
              <div className="entry-list">
                {snapshots.map((s) => (
                  <div key={s.version} className="entry-row">
                    <div>
                      <div className="entry-title">
                        v{s.version} · {s.clientDevice || "client"}
                      </div>
                      <div className="entry-sub">
                        {s.updatedAt.slice(0, 19).replace("T", " ")} · {s.entryCount} 笔
                      </div>
                    </div>
                    <button className="btn btn-soft" onClick={() => handleRestoreSnapshot(s.version)} disabled={syncBusy}>
                      {t(lang, "回滚此版", "Load", "復元")}
                    </button>
                  </div>
                ))}
                {snapshots.length === 0 && (
                  <div style={{ fontSize: 13.5, color: "var(--muted)" }}>
                    {t(lang, "暂无云端快照记录", "No snapshots yet", "履歴はまだありません")}
                  </div>
                )}
              </div>
            </div>
          </div>
        )}
      </main>

      <nav className="mobile-nav">
        {navItems.map((n) => (
          <button key={n.key} className={tab === n.key ? "active" : ""} onClick={() => setTab(n.key)}>
            {n.icon}
            <span>{n.label}</span>
          </button>
        ))}
      </nav>

      {editingEntry && (
        <EntryModal
          lang={lang}
          settings={book.settings}
          initial={editingEntry === "new" ? null : editingEntry}
          onClose={() => setEditingEntry(null)}
          onSave={handleSaveEntry}
          onDelete={handleDeleteEntry}
        />
      )}

      {toast && <div className={`toast ${toast.err ? "error" : ""}`}>{toast.msg}</div>}
    </div>
  );
};

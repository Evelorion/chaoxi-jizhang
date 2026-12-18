import React, { useEffect, useMemo, useState } from "react";
import {
  ArrowDownRight,
  ArrowUpRight,
  BarChart3,
  ChevronLeft,
  ChevronRight,
  Cloud,
  CloudDownload,
  CloudUpload,
  Copy,
  Crown,
  Download,
  Eye,
  EyeOff,
  Home,
  KeyRound,
  List,
  Lock,
  LogOut,
  Moon,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
  Smartphone,
  Sun,
  Target,
  Trash2,
  Wallet,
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
  bindVaultToAccount,
  changeOwnPassword,
  deleteMySecondaryVault,
  fetchMyVaults,
  listVaultHistory,
  logoutAccount,
  mergeLedgerBooks,
  pullCloudVault,
  pushCloudVault,
  restoreVaultSnapshot,
  rotateVaultSyncToken,
  type CloudSnapshotMeta,
  type CloudVaultMeta,
  type SyncConnection,
} from "./lib/syncApi";
import { buildEncryptedBackupEnvelope, wrapMasterKeyWithPassword } from "./lib/vaultCipher";
import { categoryLabel, t, type WebLang } from "./lib/i18n";
import { UnlockView } from "./components/UnlockView";
import { EntryModal } from "./components/EntryModal";
import { CommandPalette } from "./components/CommandPalette";
import { AdminConsole } from "./components/AdminConsole";
import { SecurityPanel } from "./components/SecurityPanel";
import { CategoryDonut, SpendAreaChart, BudgetWaveTank, MonthlyHeatmap, type HeatmapDay } from "./components/Charts";

type TabKey = "overview" | "entries" | "plan" | "insights" | "sync" | "admin";

function monthKeyOf(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return new Date().toISOString().slice(0, 7);
  const m = String(d.getMonth() + 1).padStart(2, "0");
  return `${d.getFullYear()}-${m}`;
}

function shiftMonth(ym: string, delta: number): string {
  const [y, m] = ym.split("-").map(Number);
  const d = new Date(y || 2026, (m || 1) - 1 + delta, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}

function useCountUp(target: number, durationMs = 560): number {
  const [value, setValue] = useState(target);
  useEffect(() => {
    const startVal = 0;
    const start = performance.now();
    let raf = 0;
    const step = (now: number) => {
      const p = Math.min(1, (now - start) / durationMs);
      const eased = 1 - Math.pow(1 - p, 3);
      setValue(startVal + (target - startVal) * eased);
      if (p < 1) raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
    return () => cancelAnimationFrame(raf);
  }, [target, durationMs]);
  return value;
}

export const App: React.FC = () => {
  const [book, setBook] = useState<LedgerBook | null>(null);
  const [conn, setConn] = useState<SyncConnection | null>(null);
  const [cloudVersion, setCloudVersion] = useState<number | null>(null);
  const [latestChecksum, setLatestChecksum] = useState<string>("");
  const [tab, setTab] = useState<TabKey>("overview");
  const [lang, setLang] = useState<WebLang>(() => (localStorage.getItem("zz_lang") as WebLang) || "zh");
  const [dark, setDark] = useState(() => localStorage.getItem("zz_theme") === "dark");
  const [masked, setMasked] = useState(false);
  const [selectedMonth, setSelectedMonth] = useState(() => new Date().toISOString().slice(0, 7));
  const [editingEntry, setEditingEntry] = useState<LedgerEntry | null | "new">(null);

  const [search, setSearch] = useState("");
  const [typeFilter, setTypeFilter] = useState<"all" | EntryType>("all");
  const [catFilter, setCatFilter] = useState("all");
  const [dayFilter, setDayFilter] = useState<string | null>(null);
  const [cmdOpen, setCmdOpen] = useState(false);
  const [selectedEntryIds, setSelectedEntryIds] = useState<Set<string>>(() => new Set());
  const [bulkCategory, setBulkCategory] = useState("food");

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setCmdOpen((v) => !v);
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  const [syncBusy, setSyncBusy] = useState(false);
  const [autoSyncEnabled, setAutoSyncEnabled] = useState(true);
  const [autoLockMinutes, setAutoLockMinutes] = useState<number>(() => {
    const saved = Number(localStorage.getItem("zz_auto_lock_min"));
    return Number.isFinite(saved) && saved >= 0 ? saved : 15;
  });
  const [myVaults, setMyVaults] = useState<CloudVaultMeta[]>([]);
  const otherVaultVersionsRef = React.useRef<Map<string, number>>(new Map());
  const [generatedSyncToken, setGeneratedSyncToken] = useState<string | null>(null);
  const [bindVaultId, setBindVaultId] = useState("");
  const [bindSyncToken, setBindSyncToken] = useState("");
  const [oldLoginPwd, setOldLoginPwd] = useState("");
  const [newLoginPwd, setNewLoginPwd] = useState("");
  const [dirty, setDirty] = useState(false);
  const [snapshots, setSnapshots] = useState<CloudSnapshotMeta[]>([]);
  const [toast, setToast] = useState<{ msg: string; err?: boolean } | null>(null);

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

  useEffect(() => {
    localStorage.setItem("zz_auto_lock_min", String(autoLockMinutes));
  }, [autoLockMinutes]);

  // Client idle auto-lock: wipe decrypted book & session passphrase from browser memory on inactivity
  useEffect(() => {
    if (!book || autoLockMinutes <= 0) return;
    let timer: ReturnType<typeof setTimeout> | null = null;
    const arm = () => {
      if (timer) clearTimeout(timer);
      timer = setTimeout(() => {
        sessionStorage.removeItem("zz_e2ee_pass");
        localStorage.removeItem("zz_session_token");
        setBook(null);
        setConn(null);
        setCloudVersion(null);
        setTab("overview");
        setToast({ msg: `超过 ${autoLockMinutes} 分钟未操作，已自动锁定并清除本地密钥缓存` });
      }, autoLockMinutes * 60_000);
    };
    arm();
    const events = ["pointerdown", "keydown", "scroll"];
    for (const ev of events) window.addEventListener(ev, arm, { passive: true });
    return () => {
      if (timer) clearTimeout(timer);
      for (const ev of events) window.removeEventListener(ev, arm);
    };
  }, [book, autoLockMinutes]);

  const notify = (msg: string, err = false) => {
    setToast({ msg, err });
    setTimeout(() => setToast(null), 3200);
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
      return {
        expense: 0,
        income: 0,
        net: 0,
        overallLimit: 0,
        netAssets: 0,
        subMonthly: 0,
        catTotals: [] as Array<{ cat: ReturnType<typeof categoryById>; total: number }>,
        dailySeries: [] as Array<{ day: string; amt: number }>,
        heatmapDays: [] as HeatmapDay[],
      };
    }
    let expense = 0;
    let income = 0;
    const catMap = new Map<string, number>();
    const dayMap = new Map<string, number>();
    const heatMap = new Map<number, { expense: number; count: number }>();

    for (const e of monthEntries) {
      const cny = entryAmountInCny(e, book.settings);
      const dayNum = Number(e.occurredAt.slice(8, 10)) || 0;
      if (dayNum > 0) {
        const cur = heatMap.get(dayNum) || { expense: 0, count: 0 };
        cur.count += 1;
        if (e.type === "expense") cur.expense += cny;
        heatMap.set(dayNum, cur);
      }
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

    const netAssets = book.assetAccounts.reduce((s, a) => s + a.initialBalance, 0) + income - expense;
    const subMonthly = book.subscriptions
      .filter((s) => s.active)
      .reduce((sum, s) => sum + (s.amount / Math.max(1, s.cycleMonths)), 0);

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

    const heatmapDays: HeatmapDay[] = Array.from(heatMap.entries()).map(([dayNum, info]) => ({
      date: `${selectedMonth}-${String(dayNum).padStart(2, "0")}`,
      dayNum,
      expense: info.expense,
      count: info.count,
    }));

    return { expense, income, net: income - expense, overallLimit, netAssets, subMonthly, catTotals, dailySeries, heatmapDays };
  }, [book, monthEntries, selectedMonth]);

  const filteredEntries = useMemo(() => {
    if (!book) return [];
    const q = search.trim().toLowerCase();
    return book.entries
      .filter((e) => {
        if (selectedMonth && monthKeyOf(e.occurredAt) !== selectedMonth) return false;
        if (dayFilter && e.occurredAt.slice(0, 10) !== dayFilter) return false;
        if (typeFilter !== "all" && e.type !== typeFilter) return false;
        if (catFilter !== "all" && e.categoryId !== catFilter) return false;
        if (q) {
          const hay = `${e.title} ${e.merchant} ${e.note || ""} ${(e.tags || []).join(" ")}`.toLowerCase();
          if (!hay.includes(q)) return false;
        }
        return true;
      })
      .sort((a, b) => (Date.parse(b.occurredAt) || 0) - (Date.parse(a.occurredAt) || 0));
  }, [book, selectedMonth, dayFilter, typeFilter, catFilter, search]);

  const groupedEntries = useMemo(() => {
    const groups = new Map<string, LedgerEntry[]>();
    for (const e of filteredEntries) {
      const date = e.occurredAt.slice(0, 10);
      const list = groups.get(date) || [];
      list.push(e);
      groups.set(date, list);
    }
    return Array.from(groups.entries());
  }, [filteredEntries]);

  const handleSaveEntry = (entry: LedgerEntry) => {
    updateBookState((prev) => {
      const exists = prev.entries.some((x) => x.id === entry.id);
      return {
        ...prev,
        entries: exists ? prev.entries.map((x) => (x.id === entry.id ? entry : x)) : [entry, ...prev.entries],
      };
    });
    setEditingEntry(null);
    notify(t(lang, "已保存记录", "Entry saved", "保存しました"));
  };

  const handleDeleteEntry = (id: string) => {
    updateBookState((prev) => ({
      ...prev,
      entries: prev.entries.filter((x) => x.id !== id),
    }));
    notify(t(lang, "已删除记录", "Entry deleted", "削除しました"));
  };

  const handleSyncMergeAndPush = async (silent = false) => {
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
          setLatestChecksum(retry.record.checksumSha256);
          setDirty(false);
          if (!silent) notify(t(lang, `冲突已自动合并并同步至 v${retry.record.version}`, `Merged & pushed v${retry.record.version}`, `マージ完了 v${retry.record.version}`));
        }
      } else if (pushRes.record) {
        setCloudVersion(pushRes.record.version);
        setLatestChecksum(pushRes.record.checksumSha256);
        setDirty(false);
        if (!silent) notify(t(lang, `已加密同步至云端 v${pushRes.record.version}`, `Synced E2EE v${pushRes.record.version}`, `同期完了 v${pushRes.record.version}`));
      }
      const hist = await listVaultHistory(conn);
      setSnapshots(hist.snapshots);
    } catch (e) {
      if (!silent) notify(e instanceof Error ? e.message : "同步失败", true);
    } finally {
      setSyncBusy(false);
    }
  };

  const handlePullLatest = async (silent = false) => {
    if (!conn) return;
    setSyncBusy(true);
    try {
      const { record, book: remoteBook } = await pullCloudVault(conn);
      setBook((prev) => (prev && dirty ? mergeLedgerBooks(prev, remoteBook) : remoteBook));
      setCloudVersion(record.version);
      setLatestChecksum(record.checksumSha256);
      setDirty(false);
      const hist = await listVaultHistory(conn);
      setSnapshots(hist.snapshots);
      notify(t(lang, `检测到云端新版本，已自动同步 v${record.version}`, `Auto-synced v${record.version}`, `v${record.version} 自動同期完了`));
    } catch (e) {
      const msg = e instanceof Error ? e.message : "拉取失败";
      if (silent) {
        setAutoSyncEnabled(false);
        notify(`发现云端新密文，但当前本地口令无法解密（可能更换了新密钥），已暂停自动拉取：${msg}`, true);
      } else {
        notify(msg, true);
      }
    } finally {
      setSyncBusy(false);
    }
  };

  // Auto-push local changes after 1.2s debounce
  useEffect(() => {
    if (!conn || !book || !dirty || !autoSyncEnabled || syncBusy) return;
    const timer = setTimeout(() => {
      void handleSyncMergeAndPush(true);
    }, 1200);
    return () => clearTimeout(timer);
  }, [conn, book, dirty, autoSyncEnabled, syncBusy]);

  // Auto-discover new versions / new vaults every 5s and on window focus
  useEffect(() => {
    if (!conn || !autoSyncEnabled) return;
    const checkUpdates = async () => {
      if (syncBusy) return;
      try {
        const hist = await listVaultHistory(conn);
        if (cloudVersion === null || hist.currentVersion > cloudVersion) {
          await handlePullLatest(true);
        }
        if (conn.sessionToken) {
          const mv = await fetchMyVaults(conn.serverUrl, conn.sessionToken);
          let mergedExtra = false;
          for (const v of mv.vaults) {
            if (v.vaultId === conn.vaultId) continue;
            const prevSeen = otherVaultVersionsRef.current.get(v.vaultId);
            if (prevSeen === undefined || v.version > prevSeen) {
              otherVaultVersionsRef.current.set(v.vaultId, v.version);
              if (book && v.entryCount > 0) {
                try {
                  const pulled = await pullCloudVault({ ...conn, vaultId: v.vaultId });
                  setBook((cur) => (cur ? mergeLedgerBooks(cur, pulled.book) : pulled.book));
                  setDirty(true);
                  mergedExtra = true;
                } catch {
                  // Different passphrase on external vault; ignore in silent auto-sync
                }
              }
            }
          }
          if (mergedExtra) {
            notify("已自动合并同账号下其他设备推送的新流水");
          }
          setMyVaults((prev) => {
            if (prev.length > 0 && mv.vaults.length > prev.length) {
              const prevSet = new Set(prev.map((x) => x.vaultId));
              const newlyFound = mv.vaults.find((x) => !prevSet.has(x.vaultId));
              if (newlyFound) {
                notify(`云端发现新同步账本「${newlyFound.vaultId}」，已自动尝试合并`);
              }
            }
            return mv.vaults;
          });
        }
      } catch {
        // Ignore transient network drops during background polling
      }
    };
    const interval = setInterval(() => void checkUpdates(), 5000);
    const onFocus = () => void checkUpdates();
    window.addEventListener("focus", onFocus);
    return () => {
      clearInterval(interval);
      window.removeEventListener("focus", onFocus);
    };
  }, [conn, autoSyncEnabled, syncBusy, cloudVersion]);

  const handleRestoreSnapshot = async (version: number) => {
    if (!conn) return;
    setSyncBusy(true);
    try {
      const { book: restored } = await restoreVaultSnapshot(conn, version);
      setBook(restored);
      setDirty(true);
      notify(t(lang, `已加载历史快照 v${version}，点击推送即保存为最新版本`, `Loaded v${version}. Push to save.`, `v${version} を読込済`));
    } catch (e) {
      notify(e instanceof Error ? e.message : "恢复失败", true);
    } finally {
      setSyncBusy(false);
    }
  };

  const handleExportEncryptedFile = async () => {
    if (!book) return;
    const pass = conn?.passphrase || window.prompt(t(lang, "输入导出加密口令", "Enter passphrase", "パスコード入力")) || "";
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

  const animExpense = useCountUp(stats.expense);
  const animIncome = useCountUp(stats.income);
  const animNet = useCountUp(stats.net);
  const animWorth = useCountUp(stats.netAssets);
  const [heroTilt, setHeroTilt] = useState<{ rx: number; ry: number; mx: string; my: string }>({
    rx: 0,
    ry: 0,
    mx: "75%",
    my: "20%",
  });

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
            listVaultHistory(syncConn)
              .then((h) => {
                setSnapshots(h.snapshots);
                if (h.snapshots[0]) setLatestChecksum(h.snapshots[0].checksumSha256);
              })
              .catch(() => {});
            if (syncConn.sessionToken) {
              fetchMyVaults(syncConn.serverUrl, syncConn.sessionToken)
                .then((mv) => setMyVaults(mv.vaults))
                .catch(() => {});
            }
          }
        }}
      />
    );
  }

  const isAdmin = conn?.user?.role === "admin";
  const navItems: Array<{ key: TabKey; label: string; icon: React.ReactNode; count?: number }> = [
    { key: "overview", label: t(lang, "资产总览", "Overview", "概要"), icon: <Home size={17} /> },
    { key: "entries", label: t(lang, "账本流水", "Ledger", "明細"), icon: <List size={17} />, count: monthEntries.length },
    { key: "plan", label: t(lang, "预算规划", "Plans", "予算"), icon: <Target size={17} />, count: book.budgets.length },
    { key: "insights", label: t(lang, "多维洞察", "Insights", "分析"), icon: <BarChart3 size={17} /> },
    { key: "sync", label: t(lang, "云端与安全", "Cloud E2EE", "同期"), icon: <Cloud size={17} /> },
    ...(isAdmin ? [{ key: "admin" as TabKey, label: t(lang, "系统管理", "Admin", "管理"), icon: <Crown size={17} /> }] : []),
  ];

  const pageTitle = navItems.find((n) => n.key === tab)?.label || "";
  const budgetPct = stats.overallLimit > 0 ? Math.min(100, Math.round((stats.expense / stats.overallLimit) * 100)) : 0;
  const savingsRate = stats.income > 0 ? Math.max(0, Math.round(((stats.income - stats.expense) / stats.income) * 100)) : 0;

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand-card">
          <img src="/zhizhang.svg" alt="知账" />
          <div>
            <div className="brand-name">{t(lang, "知账 ZhiZhang", "ZhiZhang", "知帳")}</div>
            <div className="brand-meta">
              <span className="status-dot-wrap">
                <span className={`status-dot ${dirty ? "warn" : ""}`} />
              </span>
              <span>
                {conn
                  ? dirty
                    ? t(lang, "待同步修改", "Pending push", "未同期")
                    : `Cloud v${cloudVersion ?? 1}`
                  : t(lang, "本地离线档案", "Local file", "ローカル")}
              </span>
            </div>
          </div>
        </div>

        <div className="nav-section-label">{t(lang, "财务工作区", "Workspace", "ワークスペース")}</div>
        {navItems.map((n) => (
          <button key={n.key} className={`nav-btn ${tab === n.key ? "active" : ""}`} onClick={() => setTab(n.key)}>
            <span className="nav-btn-left">
              {n.icon}
              <span>{n.label}</span>
            </span>
            {typeof n.count === "number" && <span className="nav-count num">{n.count}</span>}
          </button>
        ))}

        <div className="sidebar-vault-box">
          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", fontSize: 12 }}>
            <span style={{ color: "var(--muted)", fontWeight: 600 }}>
              {conn?.user ? `${isAdmin ? "👑 " : ""}${conn.user.displayName}` : (book.settings.userName || "知账用户")}
            </span>
            <span className={`badge ${isAdmin ? "badge-primary" : "badge-ok"}`} style={{ padding: "2px 8px" }}>
              {conn?.user ? (isAdmin ? "管理员" : "普通用户") : "AES-256-GCM"}
            </span>
          </div>
          {conn && (
            <button className="btn btn-soft" onClick={() => void handleSyncMergeAndPush(false)} disabled={syncBusy} style={{ width: "100%" }}>
              <RefreshCw size={14} />
              {dirty ? t(lang, "推送更改*", "Push*", "同期*") : t(lang, "立即双向同步", "Sync Now", "今すぐ同期")}
            </button>
          )}
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 6 }}>
            <button className="btn" onClick={() => setDark((d) => !d)} style={{ padding: "7px 8px" }}>
              {dark ? <Sun size={14} /> : <Moon size={14} />}
              {dark ? "浅色" : "深色"}
            </button>
            <button
              className="btn"
              onClick={() => {
                sessionStorage.removeItem("zz_e2ee_pass");
                if (conn?.sessionToken) {
                  void logoutAccount(conn.serverUrl, conn.sessionToken);
                  localStorage.removeItem("zz_session_token");
                }
                setBook(null);
                setConn(null);
                setCloudVersion(null);
                setTab("overview");
              }}
              style={{ padding: "7px 8px" }}
            >
              {conn?.user ? <LogOut size={14} /> : <Lock size={14} />}
              {conn?.user ? "登出" : "锁定"}
            </button>
          </div>
        </div>
      </aside>

      <div className="workspace">
        <header className="sticky-header">
          <div className="header-title-group">
            <h1 className="page-title">{pageTitle}</h1>
            <div className="month-stepper">
              <button type="button" onClick={() => setSelectedMonth((m) => shiftMonth(m, -1))} title="Prev Month">
                <ChevronLeft size={16} />
              </button>
              <input
                type="month"
                value={selectedMonth}
                onChange={(e) => setSelectedMonth(e.target.value)}
              />
              <button type="button" onClick={() => setSelectedMonth((m) => shiftMonth(m, 1))} title="Next Month">
                <ChevronRight size={16} />
              </button>
            </div>
            {dirty && <span className="badge badge-warn">{t(lang, "有本地修改未推送", "Unsynced changes", "未同期あり")}</span>}
          </div>

          <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
            <button className="btn" onClick={() => setCmdOpen(true)} title="Ctrl/Cmd + K">
              <Search size={15} />
              {t(lang, "快查", "Quick Search", "検索")}
              <kbd className="kbd-hint">⌘K</kbd>
            </button>
            <button className="btn" onClick={() => setMasked((m) => !m)}>
              {masked ? <EyeOff size={15} /> : <Eye size={15} />}
              {masked ? t(lang, "隐私遮罩中", "Hidden", "非表示") : t(lang, "金额可见", "Visible", "表示中")}
            </button>
            <div className="seg-control">
              {(["zh", "en", "ja"] as WebLang[]).map((item) => (
                <button key={item} type="button" className={lang === item ? "active" : ""} onClick={() => setLang(item)}>
                  {item === "zh" ? "中" : item === "en" ? "EN" : "日"}
                </button>
              ))}
            </div>
            <button className="btn btn-primary" onClick={() => setEditingEntry("new")}>
              <Plus size={16} />
              {t(lang, "记一笔", "New Entry", "記録")}
            </button>
          </div>
        </header>

        <main className="main-area">
          <div key={tab} className="anim-enter">
          {tab === "overview" && (
            <>
              <div className="bento-hero-grid">
                <section
                  className="metal-hero anim-rise"
                  onMouseMove={(e) => {
                    const rect = e.currentTarget.getBoundingClientRect();
                    const px = (e.clientX - rect.left) / rect.width;
                    const py = (e.clientY - rect.top) / rect.height;
                    setHeroTilt({
                      rx: (0.5 - py) * 6,
                      ry: (px - 0.5) * 7,
                      mx: `${Math.round(px * 100)}%`,
                      my: `${Math.round(py * 100)}%`,
                    });
                  }}
                  onMouseLeave={() => setHeroTilt({ rx: 0, ry: 0, mx: "75%", my: "20%" })}
                  style={{
                    transform: `rotateX(${heroTilt.rx}deg) rotateY(${heroTilt.ry}deg)`,
                    ["--mx" as string]: heroTilt.mx,
                    ["--my" as string]: heroTilt.my,
                  }}
                >
                  <div className="metal-hero-sheen" />
                  <div className="metal-hero-grain" />
                  <div style={{ position: "relative", display: "flex", justifyContent: "space-between", alignItems: "flex-start" }}>
                    <div>
                      <div className="hero-kicker">
                        <ShieldCheck size={14} color="#5eead4" />
                        <span>{selectedMonth} · {t(lang, "本月综合支出 (CNY 折算)", "Monthly Outflow", "今月の支出合計")}</span>
                      </div>
                      <div className={`hero-amount num privacy-blur ${masked ? "is-masked" : ""}`}>
                        {formatMoney(animExpense, "CNY", false)}
                      </div>
                      <div className="hero-subline">
                        {monthEntries.length} {t(lang, "笔多币种流水已本地解密", "decrypted entries", "件を復号表示中")}
                      </div>
                    </div>
                    <span className="badge" style={{ background: "rgba(255,255,255,0.12)", color: "#fff", border: "1px solid rgba(255,255,255,0.18)" }}>
                      {conn ? `E2EE · v${cloudVersion ?? 1}` : "Offline Backup"}
                    </span>
                  </div>

                  <div className="hero-kpis">
                    <div className="hero-kpi">
                      <div className="hero-kpi-label" style={{ display: "flex", alignItems: "center", gap: 4 }}>
                        <ArrowDownRight size={13} color="#6ee7b7" />
                        {t(lang, "本月收入", "Income", "収入")}
                      </div>
                      <div className={`hero-kpi-val num privacy-blur ${masked ? "is-masked" : ""}`}>
                        {formatMoney(animIncome, "CNY", false)}
                      </div>
                    </div>
                    <div className="hero-kpi">
                      <div className="hero-kpi-label" style={{ display: "flex", alignItems: "center", gap: 4 }}>
                        <ArrowUpRight size={13} color="#5eead4" />
                        {t(lang, "月度净结余", "Net Cashflow", "純残高")}
                      </div>
                      <div className={`hero-kpi-val num privacy-blur ${masked ? "is-masked" : ""}`}>
                        {formatMoney(animNet, "CNY", false)}
                      </div>
                    </div>
                    <div className="hero-kpi">
                      <div className="hero-kpi-label" style={{ display: "flex", alignItems: "center", gap: 4 }}>
                        <Wallet size={13} color="#fbbf24" />
                        {t(lang, "账户净资产", "Net Worth", "純資産")}
                      </div>
                      <div className={`hero-kpi-val num privacy-blur ${masked ? "is-masked" : ""}`}>
                        {formatMoney(animWorth, "CNY", false)}
                      </div>
                    </div>
                  </div>
                </section>

                <section className="card anim-rise" style={{ animationDelay: "70ms", display: "flex", flexDirection: "column", justifyContent: "space-between", gap: 12 }}>
                  <div className="card-head" style={{ marginBottom: 4 }}>
                    <h3 className="card-title">{t(lang, "预算与储蓄健康度", "Budget & Savings", "予算・貯蓄ヘルス")}</h3>
                    <span className={`badge ${budgetPct > 85 ? "badge-warn" : "badge-ok"}`}>
                      {stats.overallLimit > 0 ? `${budgetPct}%` : "未设限"}
                    </span>
                  </div>

                  <BudgetWaveTank
                    pct={budgetPct}
                    spentText={formatMoney(stats.expense, "CNY", false)}
                    limitText={stats.overallLimit > 0 ? formatMoney(stats.overallLimit, "CNY", false) : "未设置"}
                    masked={masked}
                  />

                  <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                    <div style={{ padding: 12, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                      <div style={{ fontSize: 11.5, color: "var(--muted)", fontWeight: 600 }}>月储蓄率</div>
                      <div className="num" style={{ fontSize: 21, fontWeight: 800, color: "var(--income)", marginTop: 3 }}>
                        {savingsRate}%
                      </div>
                    </div>
                    <div style={{ padding: 12, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                      <div style={{ fontSize: 11.5, color: "var(--muted)", fontWeight: 600 }}>订阅目标数</div>
                      <div className="num" style={{ fontSize: 21, fontWeight: 800, marginTop: 3 }}>
                        {book.subscriptions.length + book.goals.length}
                      </div>
                    </div>
                  </div>
                </section>
              </div>

              <div className="grid-2" style={{ marginBottom: 18 }}>
                <section className="card anim-rise" style={{ animationDelay: "120ms" }}>
                  <div className="card-head">
                    <h3 className="card-title">{t(lang, "支出曲线趋势", "Spend Curve", "支出推移")}</h3>
                    <span className="badge badge-primary">{selectedMonth}</span>
                  </div>
                  <SpendAreaChart data={stats.dailySeries} masked={masked} />
                </section>

                <section className="card anim-rise" style={{ animationDelay: "180ms" }}>
                  <div className="card-head">
                    <h3 className="card-title">{t(lang, "分类占比结构", "Category Share", "カテゴリ内訳")}</h3>
                    <span className="badge badge-primary">{stats.catTotals.length} 类</span>
                  </div>
                  <CategoryDonut
                    slices={stats.catTotals.map((c) => ({
                      id: c.cat.id,
                      label: categoryLabel(lang, c.cat.id, c.cat.name),
                      emoji: c.cat.emoji,
                      color: c.cat.color,
                      value: c.total,
                    }))}
                    total={stats.expense}
                    masked={masked}
                  />
                </section>
              </div>

              <section className="card anim-rise" style={{ animationDelay: "230ms" }}>
                <div className="card-head">
                  <h3 className="card-title">{t(lang, "最近消费动态", "Recent Activity", "最近の取引")}</h3>
                  <button className="btn btn-soft" onClick={() => setTab("entries")}>
                    {t(lang, "进入完整流水表", "View Ledger", "すべて見る")}
                  </button>
                </div>
                <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                  {monthEntries.slice(0, 6).map((e, idx) => {
                    const cat = categoryById(e.categoryId, book.settings);
                    const cnyVal = entryAmountInCny(e, book.settings);
                    return (
                      <div key={e.id} className="ledger-row" style={{ animationDelay: `${250 + idx * 45}ms` }} onClick={() => setEditingEntry(e)}>
                        <div className="ledger-left">
                          <div className="cat-icon" style={{ background: `${cat.color}1a`, border: `1px solid ${cat.color}33` }}>
                            {cat.emoji}
                          </div>
                          <div style={{ minWidth: 0 }}>
                            <div className="ledger-title">{e.title || e.merchant || categoryLabel(lang, cat.id, cat.name)}</div>
                            <div className="ledger-meta">
                              <span className="mono">{e.occurredAt.slice(5, 16).replace("T", " ")}</span>
                              {e.merchant && <span>· {e.merchant}</span>}
                              {e.sourceLabel && <span className="source-chip">{e.sourceLabel}</span>}
                            </div>
                          </div>
                        </div>
                        <div className="ledger-amt">
                          <div
                            className="ledger-amt-main num"
                            style={{ color: e.type === "income" ? "var(--income)" : "var(--text)" }}
                          >
                            {e.type === "income" ? "+" : e.type === "expense" ? "-" : ""}
                            {formatMoney(e.amount, e.currency, masked)}
                          </div>
                          {e.currency !== "CNY" && (
                            <div className="ledger-amt-sub num">≈ {formatMoney(cnyVal, "CNY", masked)}</div>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </section>
            </>
          )}

          {tab === "entries" && (
            <section className="card">
              <div className="card-head">
                <h3 className="card-title">
                  {t(lang, "全部流水明细", "Transactions", "明細一覧")}
                  <span className="badge badge-primary num">{filteredEntries.length} 笔</span>
                  {dayFilter && (
                    <button
                      type="button"
                      className="badge badge-warn"
                      style={{ border: 0, cursor: "pointer" }}
                      onClick={() => setDayFilter(null)}
                    >
                      {dayFilter} ×
                    </button>
                  )}
                </h3>
                <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                  {filteredEntries.length > 0 && (
                    <button
                      type="button"
                      className="btn"
                      onClick={() => {
                        if (selectedEntryIds.size === filteredEntries.length) {
                          setSelectedEntryIds(new Set());
                        } else {
                          setSelectedEntryIds(new Set(filteredEntries.map((x) => x.id)));
                        }
                      }}
                    >
                      {selectedEntryIds.size === filteredEntries.length
                        ? t(lang, "取消全选", "Unselect All", "全解除")
                        : t(lang, "全选筛选结果", "Select All", "全選択")}
                    </button>
                  )}
                  <button className="btn" onClick={handleExportCsv}>
                    <Download size={14} />
                    {t(lang, "导出 CSV", "Export CSV", "CSV 出力")}
                  </button>
                </div>
              </div>

              <div className="grid-3" style={{ marginBottom: 18 }}>
                <div style={{ position: "relative" }}>
                  <Search size={15} style={{ position: "absolute", left: 12, top: 13, color: "var(--muted)" }} />
                  <input
                    className="input"
                    style={{ paddingLeft: 34 }}
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    placeholder={t(lang, "搜索商户、标题、备注…", "Search merchant, title…", "検索…")}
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

              <div style={{ display: "flex", flexDirection: "column", gap: 18 }}>
                {groupedEntries.map(([date, list]) => {
                  const dayExp = list
                    .filter((x) => x.type === "expense")
                    .reduce((s, x) => s + entryAmountInCny(x, book.settings), 0);
                  return (
                    <div key={date}>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 12, color: "var(--muted)", fontWeight: 700, padding: "0 6px 8px" }}>
                        <span className="mono">{date}</span>
                        <span className="num">当日支出 {formatMoney(dayExp, "CNY", masked)}</span>
                      </div>
                      <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                        {list.map((e) => {
                          const cat = categoryById(e.categoryId, book.settings);
                          const cnyVal = entryAmountInCny(e, book.settings);
                          const isChecked = selectedEntryIds.has(e.id);
                          return (
                            <div key={e.id} className="ledger-row" onClick={() => setEditingEntry(e)}>
                              <div className="ledger-left">
                                <input
                                  type="checkbox"
                                  checked={isChecked}
                                  onClick={(ev) => ev.stopPropagation()}
                                  onChange={() => {
                                    setSelectedEntryIds((prev) => {
                                      const next = new Set(prev);
                                      if (next.has(e.id)) next.delete(e.id);
                                      else next.add(e.id);
                                      return next;
                                    });
                                  }}
                                  style={{ width: 16, height: 16, accentColor: "var(--primary)", cursor: "pointer", flexShrink: 0 }}
                                />
                                <div className="cat-icon" style={{ background: `${cat.color}1a`, border: `1px solid ${cat.color}33` }}>
                                  {cat.emoji}
                                </div>
                                <div style={{ minWidth: 0 }}>
                                  <div className="ledger-title">{e.title || e.merchant || categoryLabel(lang, cat.id, cat.name)}</div>
                                  <div className="ledger-meta">
                                    <span className="mono">{e.occurredAt.slice(11, 16)}</span>
                                    <select
                                      className="inline-cat-pill"
                                      value={e.categoryId}
                                      onClick={(ev) => ev.stopPropagation()}
                                      onChange={(ev) => {
                                        const nextCat = ev.target.value;
                                        updateBookState((prev) => ({
                                          ...prev,
                                          entries: prev.entries.map((item) =>
                                            item.id === e.id ? { ...item, categoryId: nextCat } : item,
                                          ),
                                        }));
                                        notify(t(lang, "已行内切换分类", "Category updated", "カテゴリ更新"));
                                      }}
                                    >
                                      {allCategories(book.settings).map((c) => (
                                        <option key={c.id} value={c.id}>
                                          {c.emoji} {categoryLabel(lang, c.id, c.name)}
                                        </option>
                                      ))}
                                    </select>
                                    {e.merchant && <span>· {e.merchant}</span>}
                                    {e.sourceLabel && <span className="source-chip">{e.sourceLabel}</span>}
                                  </div>
                                </div>
                              </div>
                              <div className="ledger-amt">
                                <div className="ledger-amt-main num" style={{ color: e.type === "income" ? "var(--income)" : "var(--text)" }}>
                                  {e.type === "income" ? "+" : e.type === "expense" ? "-" : ""}
                                  {formatMoney(e.amount, e.currency, masked)}
                                </div>
                                {e.currency !== "CNY" && (
                                  <div className="ledger-amt-sub num">≈ {formatMoney(cnyVal, "CNY", masked)}</div>
                                )}
                              </div>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  );
                })}
                {groupedEntries.length === 0 && (
                  <div style={{ textAlign: "center", padding: 36, color: "var(--muted)" }}>
                    {t(lang, "暂无符合条件的记录", "No entries found", "一致する明細がありません")}
                  </div>
                )}
              </div>

              {selectedEntryIds.size > 0 && (
                <div className="bulk-dock">
                  <strong className="num" style={{ fontSize: 13 }}>
                    已选择 {selectedEntryIds.size} 笔流水
                  </strong>
                  <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                    <select
                      className="select"
                      style={{ width: "auto", padding: "7px 12px" }}
                      value={bulkCategory}
                      onChange={(e) => setBulkCategory(e.target.value)}
                    >
                      {allCategories(book.settings).map((c) => (
                        <option key={c.id} value={c.id}>
                          {c.emoji} {categoryLabel(lang, c.id, c.name)}
                        </option>
                      ))}
                    </select>
                    <button
                      type="button"
                      className="btn btn-primary"
                      onClick={() => {
                        const count = selectedEntryIds.size;
                        updateBookState((prev) => ({
                          ...prev,
                          entries: prev.entries.map((item) =>
                            selectedEntryIds.has(item.id) ? { ...item, categoryId: bulkCategory } : item,
                          ),
                        }));
                        setSelectedEntryIds(new Set());
                        notify(t(lang, `已批量更新 ${count} 笔分类`, `Updated ${count} entries`, `${count}件更新`));
                      }}
                    >
                      批量改分类
                    </button>
                    <button
                      type="button"
                      className="btn btn-danger"
                      onClick={() => {
                        const count = selectedEntryIds.size;
                        updateBookState((prev) => ({
                          ...prev,
                          entries: prev.entries.filter((item) => !selectedEntryIds.has(item.id)),
                        }));
                        setSelectedEntryIds(new Set());
                        notify(t(lang, `已批量删除 ${count} 笔记录`, `Deleted ${count} entries`, `${count}件削除`));
                      }}
                    >
                      <Trash2 size={14} /> 批量删除
                    </button>
                    <button type="button" className="btn" onClick={() => setSelectedEntryIds(new Set())}>
                      取消
                    </button>
                  </div>
                </div>
              )}
            </section>
          )}

          {tab === "plan" && (
            <div className="grid-2">
              <section className="card">
                <div className="card-head">
                  <h3 className="card-title">{t(lang, "预算信封", "Budgets", "予算管理")}</h3>
                  <span className="badge">{book.budgets.length} 项</span>
                </div>
                <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 90px auto", gap: 8, marginBottom: 14 }}>
                  <select className="select" value={newBudgetCat} onChange={(e) => setNewBudgetCat(e.target.value)}>
                    {allCategories(book.settings)
                      .filter((c) => c.type === "expense")
                      .map((c) => (
                        <option key={c.id} value={c.id}>
                          {c.emoji} {c.name}
                        </option>
                      ))}
                  </select>
                  <input className="input" value={newBudgetName} onChange={(e) => setNewBudgetName(e.target.value)} placeholder="预算名称" />
                  <input className="input num" type="number" value={newBudgetLimit} onChange={(e) => setNewBudgetLimit(e.target.value)} placeholder="限额" />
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
                      <div key={b.id} style={{ padding: 14, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 8 }}>
                          <strong>{b.name}</strong>
                          <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
                            <span className="num" style={{ fontSize: 13 }}>
                              {formatMoney(spent, "CNY", masked)} / {formatMoney(b.limitAmount, "CNY", masked)}
                            </span>
                            <button
                              className="btn"
                              style={{ padding: 5 }}
                              onClick={() => updateBookState((prev) => ({ ...prev, budgets: prev.budgets.filter((x) => x.id !== b.id) }))}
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
              </section>

              <section className="card">
                <div className="card-head">
                  <h3 className="card-title">{t(lang, "自定义分类与资产目标", "Categories & Goals", "カテゴリ・目標")}</h3>
                  <span className="badge badge-primary">手机端自动同步</span>
                </div>
                <div style={{ display: "flex", gap: 8, marginBottom: 14 }}>
                  <input
                    className="input"
                    style={{ width: 62, textAlign: "center" }}
                    value={newCustomCatEmoji}
                    onChange={(e) => setNewCustomCatEmoji(e.target.value)}
                  />
                  <input
                    className="input"
                    value={newCustomCatName}
                    onChange={(e) => setNewCustomCatName(e.target.value)}
                    placeholder="添加自定义分类（如：精品咖啡 / 盲盒）"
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
                        colorHex: 0xff0d9488,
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
                <div style={{ display: "flex", flexWrap: "wrap", gap: 8, marginBottom: 20 }}>
                  {(book.settings.customCategories || []).map((c) => (
                    <span key={c.id} className="badge badge-primary" style={{ padding: "6px 12px" }}>
                      {c.emoji} {c.name}
                      <button
                        type="button"
                        style={{ border: 0, background: "transparent", cursor: "pointer", marginLeft: 5, fontWeight: 700 }}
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

                <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                  <div style={{ padding: 14, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                    <div style={{ fontSize: 12, color: "var(--muted)" }}>月度固定订阅</div>
                    <div className="num" style={{ fontSize: 20, fontWeight: 800, marginTop: 4 }}>
                      {book.subscriptions.length} 项
                    </div>
                  </div>
                  <div style={{ padding: 14, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                    <div style={{ fontSize: 12, color: "var(--muted)" }}>账户期初总资产</div>
                    <div className="num" style={{ fontSize: 20, fontWeight: 800, marginTop: 4 }}>
                      {formatMoney(book.assetAccounts.reduce((s, a) => s + a.initialBalance, 0), "CNY", masked)}
                    </div>
                  </div>
                </div>
              </section>
            </div>
          )}

          {tab === "insights" && (
            <>
              <section className="card" style={{ marginBottom: 18 }}>
                <div className="card-head">
                  <h3 className="card-title">{t(lang, "月度消费热力日历", "Spend Heatmap", "月間支出ヒートマップ")}</h3>
                  <span className="badge badge-primary">{selectedMonth}</span>
                </div>
                <MonthlyHeatmap
                  selectedMonth={selectedMonth}
                  days={stats.heatmapDays}
                  selectedDate={dayFilter}
                  masked={masked}
                  onSelectDate={(isoDate) => {
                    setDayFilter((prev) => (prev === isoDate ? null : isoDate));
                    setTab("entries");
                  }}
                />
              </section>
              <div className="grid-2">
                <section className="card">
                  <div className="card-head">
                    <h3 className="card-title">{t(lang, "商户支出排行", "Top Merchants", "店舗別ランキング")}</h3>
                    <span className="badge">Top 8</span>
                  </div>
                  <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                    {(() => {
                      const list = Object.entries(
                        monthEntries
                          .filter((e) => e.type === "expense")
                          .reduce<Record<string, number>>((acc, e) => {
                            const key = e.merchant || e.title || "其他";
                            acc[key] = (acc[key] || 0) + entryAmountInCny(e, book.settings);
                            return acc;
                          }, {}),
                      )
                        .sort((a, b) => b[1] - a[1])
                        .slice(0, 8);
                      const topVal = list[0]?.[1] || 1;
                      return list.map(([m, total], idx) => (
                        <div key={m} style={{ padding: "10px 12px", borderRadius: 12, background: "var(--surface-2)" }}>
                          <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13.5, marginBottom: 6 }}>
                            <span>
                              <strong style={{ color: "var(--muted)", marginRight: 8 }}>#{idx + 1}</strong>
                              {m}
                            </span>
                            <strong className="num">{formatMoney(total, "CNY", masked)}</strong>
                          </div>
                          <div className="progress-track">
                            <div className="progress-fill" style={{ width: `${Math.round((total / topVal) * 100)}%`, background: "var(--primary)" }} />
                          </div>
                        </div>
                      ));
                    })()}
                  </div>
                </section>

                <section className="card">
                  <div className="card-head">
                    <h3 className="card-title">{t(lang, "消费心情与实时汇率", "Moods & FX Rates", "気分・為替レート")}</h3>
                  </div>
                  <div style={{ display: "flex", flexWrap: "wrap", gap: 8, marginBottom: 18 }}>
                    {CURRENCIES.filter((c) => c.code !== "CNY").map((c) => {
                      const r = book.settings.currencyRates?.[c.code] || book.settings.autoCurrencyRates?.[c.code];
                      if (!r) return null;
                      return (
                        <span key={c.code} className="badge badge-primary num" style={{ padding: "6px 11px" }}>
                          1 {c.code} ≈ ¥{r.toFixed(4)}
                        </span>
                      );
                    })}
                  </div>
                  <div style={{ display: "grid", gridTemplateColumns: "repeat(2, 1fr)", gap: 10 }}>
                    {MOODS.map((m) => {
                      const sum = monthEntries
                        .filter((e) => e.type === "expense" && (e.mood || "none") === m.id)
                        .reduce((s, e) => s + entryAmountInCny(e, book.settings), 0);
                      return (
                        <div key={m.id} style={{ padding: 14, borderRadius: 14, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                          <div style={{ fontSize: 13, fontWeight: 600 }}>
                            {m.emoji} {m.label}
                          </div>
                          <div className="num" style={{ fontSize: 17, fontWeight: 800, marginTop: 6 }}>
                            {formatMoney(sum, "CNY", masked)}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </section>
              </div>
            </>
          )}

          {tab === "sync" && (
            <>
            <div className="grid-2">
              <section className="card" style={{ display: "flex", flexDirection: "column", justifyContent: "space-between", gap: 18 }}>
                <div>
                  <div className="card-head">
                    <h3 className="card-title">
                      <ShieldCheck size={18} color="var(--income)" />
                      {t(lang, "端到端加密云控制中心", "E2EE Sync Control", "暗号化同期センター")}
                    </h3>
                    <span className="badge badge-ok">{conn ? `v${cloudVersion ?? 1} · 在线` : "离线文件"}</span>
                  </div>

                  {conn ? (
                    <div style={{ display: "flex", flexDirection: "column", gap: 10, padding: 14, borderRadius: 16, background: "var(--surface-2)", border: "1px solid var(--border)" }}>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13 }}>
                        <span style={{ color: "var(--muted)" }}>同步节点</span>
                        <span className="mono">{conn.serverUrl}</span>
                      </div>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13 }}>
                        <span style={{ color: "var(--muted)" }}>账本 ID (Vault ID)</span>
                        <span className="mono" style={{ fontWeight: 700 }}>{conn.vaultId}</span>
                      </div>
                      <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13 }}>
                        <span style={{ color: "var(--muted)" }}>加密协议</span>
                        <span className="mono">cx2 · PBKDF2(210k) + AES-256-GCM</span>
                      </div>
                      {latestChecksum && (
                        <div style={{ display: "flex", justifyContent: "space-between", fontSize: 13 }}>
                          <span style={{ color: "var(--muted)" }}>密文 SHA-256</span>
                          <span className="mono">{latestChecksum.slice(0, 16)}…</span>
                        </div>
                      )}
                    </div>
                  ) : (
                    <div style={{ fontSize: 13.5, color: "var(--muted)" }}>
                      当前通过本地 `.json` 文件打开。锁定退出后切换到「云端密文连接」即可实时与手机端合并同步。
                    </div>
                  )}

                  {conn && (
                    <div style={{ display: "flex", gap: 10, marginTop: 14, flexWrap: "wrap", alignItems: "center" }}>
                      <button className="btn btn-primary" onClick={() => void handleSyncMergeAndPush(false)} disabled={syncBusy}>
                        <CloudUpload size={15} />
                        {t(lang, "本地加密并推送合并", "Encrypt, Merge & Push", "暗号化して同期")}
                      </button>
                      <button className="btn btn-soft" onClick={() => void handlePullLatest(false)} disabled={syncBusy}>
                        <CloudDownload size={15} />
                        {t(lang, "从云端拉取最新密文", "Pull Latest Ciphertext", "最新密文を取得")}
                      </button>
                      <label style={{ display: "inline-flex", alignItems: "center", gap: 6, fontSize: 12.5, cursor: "pointer" }}>
                        <input
                          type="checkbox"
                          checked={autoSyncEnabled}
                          onChange={(e) => setAutoSyncEnabled(e.target.checked)}
                        />
                        <span>有新版本/变更时自动同步</span>
                      </label>
                      <label style={{ display: "inline-flex", alignItems: "center", gap: 6, fontSize: 12.5 }}>
                        <span style={{ color: "var(--muted)" }}>闲置锁定:</span>
                        <select
                          className="inline-cat-pill"
                          value={autoLockMinutes}
                          onChange={(e) => setAutoLockMinutes(Number(e.target.value))}
                        >
                          <option value={5}>5 分钟</option>
                          <option value={15}>15 分钟</option>
                          <option value={30}>30 分钟</option>
                          <option value={0}>关闭</option>
                        </select>
                      </label>
                    </div>
                  )}

                  {conn?.sessionToken && (
                    <div style={{ marginTop: 16, padding: 14, borderRadius: 16, background: "var(--surface-2)", border: "1px solid var(--border)", display: "flex", flexDirection: "column", gap: 12 }}>
                      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", flexWrap: "wrap", gap: 8 }}>
                        <strong style={{ fontSize: 13.5 }}>
                          {isAdmin ? "👑 管理员账号" : "👤 普通用户账号"}：{conn.user?.displayName} (@{conn.user?.username})
                        </strong>
                        <button
                          type="button"
                          className="btn btn-soft"
                          style={{ padding: "6px 10px", fontSize: 12 }}
                          onClick={() => {
                            if (!conn.sessionToken) return;
                            void rotateVaultSyncToken(conn.serverUrl, conn.sessionToken, conn.vaultId)
                              .then((res) => {
                                setGeneratedSyncToken(res.syncToken);
                                notify("已生成专属手机 Sync Token");
                              })
                              .catch((err) => notify(err instanceof Error ? err.message : "生成失败", true));
                          }}
                        >
                          <KeyRound size={13} /> 生成手机 Sync Token
                        </button>
                      </div>

                      {generatedSyncToken && (
                        <div className="badge badge-ok" style={{ padding: "9px 12px", borderRadius: 10, justifyContent: "space-between", width: "100%" }}>
                          <span className="mono" style={{ fontSize: 12 }}>手机 Sync Token: {generatedSyncToken}</span>
                          <button
                            type="button"
                            className="btn"
                            style={{ padding: "3px 8px", fontSize: 11.5 }}
                            onClick={() => {
                              navigator.clipboard?.writeText(generatedSyncToken);
                              notify("已复制 Sync Token");
                            }}
                          >
                            复制
                          </button>
                        </div>
                      )}

                      {myVaults.length > 0 && (
                        <div style={{ display: "flex", flexWrap: "wrap", gap: 6, alignItems: "center" }}>
                          <span style={{ fontSize: 12, color: "var(--muted)" }}>
                            {myVaults.length > 1 ? "检测到同名下多个账本：" : "当前唯一账号账本："}
                          </span>
                          {myVaults.map((v) => (
                            <button
                              key={v.vaultId}
                              type="button"
                              className={`btn ${v.vaultId === conn.vaultId ? "btn-primary" : ""}`}
                              style={{ padding: "4px 10px", fontSize: 12 }}
                              onClick={() => {
                                if (v.vaultId === conn.vaultId) return;
                                const nextConn: SyncConnection = { ...conn, vaultId: v.vaultId };
                                void pullCloudVault(nextConn)
                                  .then(({ record, book: nextBook }) => {
                                    setConn(nextConn);
                                    setBook(nextBook);
                                    setCloudVersion(record.version);
                                    setLatestChecksum(record.checksumSha256);
                                    setDirty(false);
                                    notify(`已切换到账本「${v.vaultId}」`);
                                  })
                                  .catch((err) => notify(`切换账本失败（若该账本使用了独立口令，请重新输入口令）：${err instanceof Error ? err.message : ""}`, true));
                              }}
                            >
                              {v.vaultId} (v{v.version} · {v.entryCount}笔)
                            </button>
                          ))}
                          {myVaults.length > 1 && conn.sessionToken && conn.user?.defaultVaultId && (
                            <button
                              type="button"
                              className="btn btn-soft"
                              style={{ padding: "4px 10px", fontSize: 12 }}
                              disabled={syncBusy}
                              onClick={() => {
                                if (!conn.sessionToken || !conn.user?.defaultVaultId || !book) return;
                                const primaryId = conn.user.defaultVaultId;
                                setSyncBusy(true);
                                void (async () => {
                                  let mergedBook = book;
                                  const mergedSecondaryIds: string[] = [];
                                  for (const v of myVaults) {
                                    if (v.vaultId === conn.vaultId) continue;
                                    try {
                                      const { book: otherBook } = await pullCloudVault({ ...conn, vaultId: v.vaultId });
                                      mergedBook = mergeLedgerBooks(mergedBook, otherBook);
                                      if (v.vaultId !== primaryId) mergedSecondaryIds.push(v.vaultId);
                                    } catch {
                                      // Skip if encrypted with a different manual passphrase
                                    }
                                  }
                                  if (conn.vaultId !== primaryId) {
                                    mergedSecondaryIds.push(conn.vaultId);
                                  }
                                  const primaryConn: SyncConnection = { ...conn, vaultId: primaryId };
                                  const pushRes = await pushCloudVault(primaryConn, mergedBook, null, true);
                                  const finalRec = pushRes.record;
                                  for (const dupId of mergedSecondaryIds) {
                                    await deleteMySecondaryVault(conn.serverUrl, conn.sessionToken!, dupId).catch(() => {});
                                  }
                                  const mv = await fetchMyVaults(conn.serverUrl, conn.sessionToken!);
                                  setConn(primaryConn);
                                  setBook(mergedBook);
                                  setMyVaults(mv.vaults);
                                  setCloudVersion(finalRec?.version ?? 1);
                                  setLatestChecksum(finalRec?.checksumSha256 ?? "");
                                  setDirty(false);
                                  notify(`已全部合并至唯一主账本「${primaryId}」（共 ${mergedBook.entries.length} 笔）`);
                                })()
                                  .catch((err) => notify(err instanceof Error ? err.message : "合并失败", true))
                                  .finally(() => setSyncBusy(false));
                              }}
                            >
                              一键合并为唯一主账本
                            </button>
                          )}
                        </div>
                      )}

                      <details style={{ fontSize: 12, color: "var(--muted)" }}>
                        <summary style={{ cursor: "pointer", userSelect: "none" }}>
                          高级：手动认领外部 Sync Token 旧库
                        </summary>
                        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr auto", gap: 8, marginTop: 8 }}>
                          <input className="input mono" value={bindVaultId} onChange={(e) => setBindVaultId(e.target.value)} placeholder="认领手机账本 ID" />
                          <input className="input" type="password" value={bindSyncToken} onChange={(e) => setBindSyncToken(e.target.value)} placeholder="对应 Sync Token" />
                          <button
                            type="button"
                            className="btn"
                            onClick={() => {
                              if (!conn.sessionToken || !bindVaultId.trim()) return;
                              void bindVaultToAccount(conn.serverUrl, conn.sessionToken, bindVaultId.trim(), bindSyncToken.trim())
                                .then((res) => {
                                  setMyVaults(res.vaults);
                                  setBindVaultId("");
                                  setBindSyncToken("");
                                  notify("已绑定账本到当前账号");
                                })
                                .catch((err) => notify(err instanceof Error ? err.message : "绑定失败", true));
                            }}
                          >
                            绑定新库
                          </button>
                        </div>
                      </details>

                      <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr auto", gap: 8 }}>
                        <input className="input" type="password" value={oldLoginPwd} onChange={(e) => setOldLoginPwd(e.target.value)} placeholder="原登录密码" />
                        <input className="input" type="password" value={newLoginPwd} onChange={(e) => setNewLoginPwd(e.target.value)} placeholder="新登录密码 (6+位)" />
                        <button
                          type="button"
                          className="btn"
                          onClick={() => {
                            if (!conn.sessionToken || newLoginPwd.length < 6) return;
                            void (async () => {
                              const wrappedByPassword = conn.user?.hasKeyBundle
                                ? await wrapMasterKeyWithPassword(conn.passphrase, newLoginPwd)
                                : undefined;
                              await changeOwnPassword(
                                conn.serverUrl,
                                conn.sessionToken!,
                                oldLoginPwd,
                                newLoginPwd,
                                wrappedByPassword,
                              );
                              setOldLoginPwd("");
                              setNewLoginPwd("");
                              notify("登录密码已修改，主密钥信封已同步重封（其他设备已下线）");
                            })().catch((err) => notify(err instanceof Error ? err.message : "修改失败", true));
                          }}
                        >
                          修改登录密码
                        </button>
                      </div>
                    </div>
                  )}
                </div>

                <div style={{ paddingTop: 14, borderTop: "1px solid var(--border)" }}>
                  <div style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13.5, fontWeight: 700, marginBottom: 10 }}>
                    <Smartphone size={15} color="var(--primary)" />
                    Android 互操作与备份导出
                  </div>
                  <div style={{ display: "flex", gap: 10, flexWrap: "wrap" }}>
                    <button className="btn" onClick={handleExportEncryptedFile}>
                      <KeyRound size={14} />
                      {t(lang, "导出 cx2 加密备份 (.json)", "Export cx2 (.json)", "cx2 暗号化出力")}
                    </button>
                    <button className="btn" onClick={handleExportCsv}>
                      <Download size={14} />
                      {t(lang, "导出本月 CSV", "Export CSV", "CSV 出力")}
                    </button>
                  </div>
                </div>
              </section>

              <section className="card">
                <div className="card-head">
                  <h3 className="card-title">{t(lang, "云端密文历史快照", "Encrypted Cloud Snapshots", "クラウド暗号化履歴")}</h3>
                  <span className="badge">最多保留 12 版</span>
                </div>
                <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                  {snapshots.map((s) => (
                    <div key={s.version} className="ledger-row" style={{ cursor: "default" }}>
                      <div>
                        <div className="ledger-title">
                          <span className="mono" style={{ marginRight: 8 }}>v{s.version}</span>
                          {s.clientDevice || "client"}
                        </div>
                        <div className="ledger-meta">
                          <span className="mono">{s.updatedAt.slice(0, 19).replace("T", " ")}</span>
                          <span>· {s.entryCount} 笔</span>
                          <span className="mono">· {s.checksumSha256.slice(0, 8)}</span>
                        </div>
                      </div>
                      <button className="btn btn-soft" onClick={() => handleRestoreSnapshot(s.version)} disabled={syncBusy}>
                        {t(lang, "加载预览", "Preview", "プレビュー")}
                      </button>
                    </div>
                  ))}
                  {snapshots.length === 0 && (
                    <div style={{ textAlign: "center", padding: 32, color: "var(--muted)", fontSize: 13.5 }}>
                      暂无云端快照记录
                    </div>
                  )}
                </div>
              </section>
            </div>
            {conn?.sessionToken && (
              <SecurityPanel
                serverUrl={conn.serverUrl}
                sessionToken={conn.sessionToken}
                user={conn.user}
                masterKey={conn.passphrase}
                onUserUpdated={(u) => setConn((prev) => (prev ? { ...prev, user: u } : prev))}
                onNotify={notify}
              />
            )}
            </>
          )}
          {tab === "admin" && isAdmin && conn?.sessionToken && conn.user && (
            <AdminConsole
              serverUrl={conn.serverUrl}
              sessionToken={conn.sessionToken}
              currentUserId={conn.user.id}
              onNotify={notify}
            />
          )}
          </div>
        </main>
      </div>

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

      <CommandPalette
        open={cmdOpen}
        onClose={() => setCmdOpen(false)}
        book={book}
        lang={lang}
        masked={masked}
        onSelectEntry={(e) => setEditingEntry(e)}
        onJumpEntriesWithSearch={(q) => {
          setSearch(q);
          setDayFilter(null);
          setTab("entries");
        }}
        onNavigateTab={setTab}
        onNewEntry={() => setEditingEntry("new")}
        onToggleDark={() => setDark((d) => !d)}
        onToggleMask={() => setMasked((m) => !m)}
      />

      {toast && <div className={`toast ${toast.err ? "error" : ""}`}>{toast.msg}</div>}
    </div>
  );
};

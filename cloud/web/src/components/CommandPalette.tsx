import React, { useEffect, useMemo, useRef, useState } from "react";
import { Command, CornerDownLeft, Eye, Moon, Plus, Search, Sparkles, X } from "lucide-react";
import {
  allCategories,
  categoryById,
  entryAmountInCny,
  formatMoney,
  type LedgerBook,
  type LedgerEntry,
} from "../types/ledger";
import { categoryLabel, t, type WebLang } from "../lib/i18n";

interface CommandPaletteProps {
  open: boolean;
  onClose: () => void;
  book: LedgerBook;
  lang: WebLang;
  masked: boolean;
  onSelectEntry: (entry: LedgerEntry) => void;
  onJumpEntriesWithSearch: (query: string) => void;
  onNavigateTab: (tab: "overview" | "entries" | "plan" | "insights" | "sync") => void;
  onNewEntry: () => void;
  onToggleDark: () => void;
  onToggleMask: () => void;
}

export const CommandPalette: React.FC<CommandPaletteProps> = ({
  open,
  onClose,
  book,
  lang,
  masked,
  onSelectEntry,
  onJumpEntriesWithSearch,
  onNavigateTab,
  onNewEntry,
  onToggleDark,
  onToggleMask,
}) => {
  const [query, setQuery] = useState("");
  const inputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    if (open) {
      setQuery("");
      setTimeout(() => inputRef.current?.focus(), 20);
    }
  }, [open]);

  const analysis = useMemo(() => {
    const q = query.trim().toLowerCase();
    const cats = allCategories(book.settings);
    const matchedCat = cats.find(
      (c) => q && (c.name.toLowerCase().includes(q) || categoryLabel(lang, c.id, c.name).toLowerCase().includes(q)),
    );

    const now = new Date();
    const thisYm = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}`;
    const prevDate = new Date(now.getFullYear(), now.getMonth() - 1, 1);
    const lastYm = `${prevDate.getFullYear()}-${String(prevDate.getMonth() + 1).padStart(2, "0")}`;

    let monthScope: string | null = null;
    if (q.includes("本月") || q.includes("这个月") || q.includes("this month")) monthScope = thisYm;
    else if (q.includes("上月") || q.includes("上个月") || q.includes("last month")) monthScope = lastYm;

    const wantExpense = q.includes("支出") || q.includes("花了") || q.includes("expense");
    const wantIncome = q.includes("收入") || q.includes("赚") || q.includes("income");
    const wantReview = q.includes("待确认") || q.includes("待审") || q.includes("review");

    // Strip natural helper words so keywords like "上月餐饮" or "星巴克" still match
    const strippedTerm = q
      .replace(/本月|这个月|上月|上个月|支出|收入|花了|多少|钱|流水|明细|搜索|待确认|待审/g, "")
      .trim();

    const hits = book.entries
      .filter((e) => {
        if (monthScope && e.occurredAt.slice(0, 7) !== monthScope) return false;
        if (wantExpense && e.type !== "expense") return false;
        if (wantIncome && e.type !== "income") return false;
        if (wantReview && !(e.tags || []).includes("待确认")) return false;
        if (matchedCat && e.categoryId === matchedCat.id) return true;
        if (!strippedTerm) return Boolean(monthScope || wantExpense || wantIncome || wantReview);
        const cat = categoryById(e.categoryId, book.settings);
        const hay = `${e.title} ${e.merchant} ${e.note || ""} ${cat.name} ${e.sourceLabel || ""} ${(e.tags || []).join(" ")}`.toLowerCase();
        return hay.includes(strippedTerm);
      })
      .sort((a, b) => (Date.parse(b.occurredAt) || 0) - (Date.parse(a.occurredAt) || 0));

    const totalExpense = hits
      .filter((e) => e.type === "expense")
      .reduce((s, e) => s + entryAmountInCny(e, book.settings), 0);
    const totalIncome = hits
      .filter((e) => e.type === "income")
      .reduce((s, e) => s + entryAmountInCny(e, book.settings), 0);

    return {
      q,
      strippedTerm,
      hits: q ? hits.slice(0, 8) : book.entries.slice(0, 5),
      totalCount: q ? hits.length : book.entries.length,
      totalExpense,
      totalIncome,
    };
  }, [book, lang, query]);

  if (!open) return null;

  const quickActions = [
    { label: t(lang, "记一笔新流水", "New Entry", "新規記録"), icon: <Plus size={14} />, run: () => { onClose(); onNewEntry(); } },
    { label: t(lang, "切换深色/浅色主题", "Toggle Theme", "テーマ切替"), icon: <Moon size={14} />, run: () => { onToggleDark(); onClose(); } },
    { label: t(lang, "切换金额隐私遮罩", "Toggle Amount Mask", "金額マスク"), icon: <Eye size={14} />, run: () => { onToggleMask(); onClose(); } },
    { label: t(lang, "跳到多维洞察与热力图", "Go to Insights", "分析へ"), icon: <Sparkles size={14} />, run: () => { onNavigateTab("insights"); onClose(); } },
  ];

  return (
    <div className="cmd-backdrop" onClick={onClose}>
      <div className="cmd-dialog" onClick={(e) => e.stopPropagation()}>
        <div className="cmd-input-row">
          <Search size={17} color="var(--primary)" />
          <input
            ref={inputRef}
            className="cmd-input"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Escape") onClose();
              if (e.key === "Enter" && analysis.hits.length > 0 && query.trim()) {
                onSelectEntry(analysis.hits[0]);
                onClose();
              }
            }}
            placeholder={t(
              lang,
              "试试输入：本月餐饮、上月支出、星巴克、待确认，或直接搜商户/备注…",
              "Try: food, Starbucks, last month, or search any entry…",
              "検索例：今月の食費、先月支出、店舗名…",
            )}
          />
          <button type="button" className="btn" style={{ padding: "5px 9px", fontSize: 12 }} onClick={onClose}>
            <X size={14} /> Esc
          </button>
        </div>

        {query.trim() && (
          <div className="cmd-summary-bar">
            <span>
              <Sparkles size={13} style={{ verticalAlign: "-2px", marginRight: 5 }} />
              {t(lang, "本地账本即时聚合：", "Instant local match:", "即時集計：")}
              <strong className="num"> {analysis.totalCount} 笔</strong>
              {analysis.totalExpense > 0 && (
                <>
                  {" · 支出 "}
                  <strong className="num">{formatMoney(analysis.totalExpense, "CNY", masked)}</strong>
                </>
              )}
              {analysis.totalIncome > 0 && (
                <>
                  {" · 收入 "}
                  <strong className="num" style={{ color: "var(--income)" }}>{formatMoney(analysis.totalIncome, "CNY", masked)}</strong>
                </>
              )}
            </span>
            {analysis.strippedTerm && (
              <button
                type="button"
                className="btn btn-soft"
                style={{ padding: "4px 10px", fontSize: 12 }}
                onClick={() => {
                  onJumpEntriesWithSearch(analysis.strippedTerm);
                  onClose();
                }}
              >
                在流水表查看 <CornerDownLeft size={12} />
              </button>
            )}
          </div>
        )}

        <div className="cmd-results">
          <div className="cmd-section-title">
            {query.trim()
              ? t(lang, "匹配流水（点击直接编辑）", "Matching Entries", "一致した明細")
              : t(lang, "最近记录", "Recent Entries", "最近の明細")}
          </div>
          {analysis.hits.map((e) => {
            const cat = categoryById(e.categoryId, book.settings);
            return (
              <button
                key={e.id}
                type="button"
                className="cmd-item"
                onClick={() => {
                  onSelectEntry(e);
                  onClose();
                }}
              >
                <span style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0 }}>
                  <span>{cat.emoji}</span>
                  <span style={{ fontWeight: 600, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                    {e.title || e.merchant || cat.name}
                  </span>
                  <span className="mono" style={{ fontSize: 11.5, color: "var(--muted)" }}>
                    {e.occurredAt.slice(0, 10)}
                  </span>
                </span>
                <span className="num" style={{ fontWeight: 700, color: e.type === "income" ? "var(--income)" : "var(--text)" }}>
                  {e.type === "income" ? "+" : e.type === "expense" ? "-" : ""}
                  {formatMoney(e.amount, e.currency, masked)}
                </span>
              </button>
            );
          })}
          {query.trim() && analysis.hits.length === 0 && (
            <div style={{ padding: "14px 12px", color: "var(--muted)", fontSize: 13 }}>
              未找到匹配「{query.trim()}」的流水记录
            </div>
          )}

          <div className="cmd-section-title" style={{ marginTop: 10 }}>
            <Command size={11} style={{ verticalAlign: "-1px", marginRight: 4 }} />
            {t(lang, "快捷操作", "Quick Actions", "クイック操作")}
          </div>
          <div className="cmd-actions-grid">
            {quickActions.map((act) => (
              <button key={act.label} type="button" className="cmd-action-chip" onClick={act.run}>
                {act.icon}
                <span>{act.label}</span>
              </button>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
};

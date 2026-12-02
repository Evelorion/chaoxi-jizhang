import React, { useState } from "react";
import { X, Trash2 } from "lucide-react";
import {
  allCategories,
  CURRENCIES,
  MOODS,
  type EntryType,
  type ExpenseMood,
  type LedgerEntry,
  type PaymentChannel,
  type VaultSettings,
} from "../types/ledger";
import { categoryLabel, t, type WebLang } from "../lib/i18n";

interface Props {
  lang: WebLang;
  settings: VaultSettings;
  initial?: LedgerEntry | null;
  onClose: () => void;
  onSave: (entry: LedgerEntry) => void;
  onDelete?: (id: string) => void;
}

function toLocalDateTimeInput(iso?: string): string {
  const d = iso ? new Date(iso) : new Date();
  if (Number.isNaN(d.getTime())) return new Date().toISOString().slice(0, 16);
  const offset = d.getTimezoneOffset() * 60_000;
  return new Date(d.getTime() - offset).toISOString().slice(0, 16);
}

export const EntryModal: React.FC<Props> = ({ lang, settings, initial, onClose, onSave, onDelete }) => {
  const [type, setType] = useState<EntryType>(initial?.type || "expense");
  const [amount, setAmount] = useState(initial ? String(initial.amount) : "");
  const [currency, setCurrency] = useState(initial?.currency || "CNY");
  const [title, setTitle] = useState(initial?.title || "");
  const [merchant, setMerchant] = useState(initial?.merchant || "");
  const [categoryId, setCategoryId] = useState(initial?.categoryId || (type === "income" ? "salary" : "daily"));
  const [channel, setChannel] = useState<PaymentChannel>(initial?.channel || "wechatPay");
  const [mood, setMood] = useState<ExpenseMood>(initial?.mood || "none");
  const [occurredLocal, setOccurredLocal] = useState(() => toLocalDateTimeInput(initial?.occurredAt));
  const [note, setNote] = useState(initial?.note || "");
  const [tagsText, setTagsText] = useState((initial?.tags || []).join(", "));

  const cats = allCategories(settings).filter((c) => c.type === type);

  const handleTypeSwitch = (next: EntryType) => {
    setType(next);
    const first = allCategories(settings).find((c) => c.type === next);
    if (first) setCategoryId(first.id);
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const num = Number(amount);
    if (!Number.isFinite(num) || num <= 0) return;

    const tags = tagsText
      .split(/[,，\s]+/)
      .map((s) => s.trim())
      .filter(Boolean);

    const entry: LedgerEntry = {
      ...(initial || {}),
      id: initial?.id || crypto.randomUUID(),
      type,
      amount: num,
      currency,
      title: title.trim() || merchant.trim() || categoryLabel(lang, categoryId, categoryId),
      merchant: merchant.trim(),
      categoryId,
      channel,
      mood,
      occurredAt: new Date(occurredLocal).toISOString(),
      note: note.trim(),
      tags,
      autoPostedAtMillis: Date.now(),
      manualOverrideFields: ["title", "categoryId", "amount"],
    };
    onSave(entry);
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal-card" onClick={(e) => e.stopPropagation()}>
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 16 }}>
          <h3 style={{ margin: 0, fontSize: 18 }}>
            {initial ? t(lang, "编辑流水", "Edit Entry", "明細を編集") : t(lang, "记一笔", "New Entry", "新規登録")}
          </h3>
          <button className="btn" type="button" onClick={onClose} style={{ padding: 8 }}>
            <X size={16} />
          </button>
        </div>

        <form onSubmit={handleSubmit} style={{ display: "flex", flexDirection: "column", gap: 14 }}>
          <div className="tabs-pill" style={{ gridTemplateColumns: "repeat(3, 1fr)" }}>
            {(["expense", "income", "transfer"] as EntryType[]).map((item) => (
              <button
                key={item}
                type="button"
                className={`tab-pill ${type === item ? "active" : ""}`}
                onClick={() => handleTypeSwitch(item)}
              >
                {item === "expense"
                  ? t(lang, "支出", "Expense", "支出")
                  : item === "income"
                    ? t(lang, "收入", "Income", "収入")
                    : t(lang, "转账", "Transfer", "振替")}
              </button>
            ))}
          </div>

          <div className="grid-2" style={{ gap: 10 }}>
            <div className="field">
              <label>{t(lang, "金额", "Amount", "金額")}</label>
              <input
                className="input"
                type="number"
                step="0.01"
                required
                value={amount}
                onChange={(e) => setAmount(e.target.value)}
                placeholder="0.00"
              />
            </div>
            <div className="field">
              <label>{t(lang, "币种", "Currency", "通貨")}</label>
              <select className="select" value={currency} onChange={(e) => setCurrency(e.target.value)}>
                {CURRENCIES.map((c) => (
                  <option key={c.code} value={c.code}>
                    {c.code} · {c.label}
                  </option>
                ))}
              </select>
            </div>
          </div>

          <div className="grid-2" style={{ gap: 10 }}>
            <div className="field">
              <label>{t(lang, "标题", "Title", "タイトル")}</label>
              <input
                className="input"
                value={title}
                onChange={(e) => setTitle(e.target.value)}
                placeholder={t(lang, "如：午饭 / 地铁通勤", "e.g. Lunch / Metro", "例：ランチ / 通勤")}
              />
            </div>
            <div className="field">
              <label>{t(lang, "商户", "Merchant", "店舗")}</label>
              <input
                className="input"
                value={merchant}
                onChange={(e) => setMerchant(e.target.value)}
                placeholder={t(lang, "如：麦当劳 / 星巴克", "e.g. Starbucks", "例：スターバックス")}
              />
            </div>
          </div>

          <div className="field">
            <label>{t(lang, "分类", "Category", "カテゴリ")}</label>
            <div className="cat-grid">
              {cats.map((c) => (
                <button
                  key={c.id}
                  type="button"
                  className={`cat-pill ${categoryId === c.id ? "active" : ""}`}
                  onClick={() => setCategoryId(c.id)}
                >
                  <span style={{ fontSize: 18 }}>{c.emoji}</span>
                  <span>{categoryLabel(lang, c.id, c.name)}</span>
                </button>
              ))}
            </div>
          </div>

          <div className="grid-2" style={{ gap: 10 }}>
            <div className="field">
              <label>{t(lang, "时间", "Date & Time", "日時")}</label>
              <input
                className="input"
                type="datetime-local"
                value={occurredLocal}
                onChange={(e) => setOccurredLocal(e.target.value)}
              />
            </div>
            <div className="field">
              <label>{t(lang, "支付渠道", "Channel", "支払方法")}</label>
              <select className="select" value={channel} onChange={(e) => setChannel(e.target.value as PaymentChannel)}>
                <option value="wechatPay">微信支付</option>
                <option value="alipay">支付宝</option>
                <option value="bankCard">银行卡</option>
                <option value="googlePay">Google Pay</option>
                <option value="cash">现金</option>
                <option value="wallet">数字钱包</option>
                <option value="savings">储蓄账户</option>
                <option value="other">其他渠道</option>
              </select>
            </div>
          </div>

          <div className="grid-2" style={{ gap: 10 }}>
            <div className="field">
              <label>{t(lang, "消费心情", "Mood", "気分")}</label>
              <select className="select" value={mood} onChange={(e) => setMood(e.target.value as ExpenseMood)}>
                {MOODS.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.emoji} {m.label}
                  </option>
                ))}
              </select>
            </div>
            <div className="field">
              <label>{t(lang, "标签 (逗号分隔)", "Tags", "タグ")}</label>
              <input className="input" value={tagsText} onChange={(e) => setTagsText(e.target.value)} placeholder="工作日, 外卖" />
            </div>
          </div>

          <div className="field">
            <label>{t(lang, "备注", "Note", "メモ")}</label>
            <input className="input" value={note} onChange={(e) => setNote(e.target.value)} />
          </div>

          <div style={{ display: "flex", justifyContent: "space-between", gap: 10, marginTop: 6 }}>
            {initial && onDelete ? (
              <button
                type="button"
                className="btn btn-danger"
                onClick={() => {
                  onDelete(initial.id);
                  onClose();
                }}
              >
                <Trash2 size={15} />
                {t(lang, "删除", "Delete", "削除")}
              </button>
            ) : (
              <span />
            )}
            <div style={{ display: "flex", gap: 8 }}>
              <button type="button" className="btn" onClick={onClose}>
                {t(lang, "取消", "Cancel", "キャンセル")}
              </button>
              <button type="submit" className="btn btn-primary">
                {t(lang, "保存", "Save", "保存")}
              </button>
            </div>
          </div>
        </form>
      </div>
    </div>
  );
};

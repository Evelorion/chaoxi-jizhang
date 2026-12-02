export type EntryType = "expense" | "income" | "transfer";

export type ExpenseMood = "none" | "angry" | "happy" | "tired" | "sad" | "chill";

export type PaymentChannel =
  | "cash"
  | "bankCard"
  | "wechatPay"
  | "alipay"
  | "googlePay"
  | "wallet"
  | "savings"
  | "other";

export interface CustomCategory {
  id: string;
  name: string;
  type: EntryType;
  emoji: string;
  colorHex: number;
}

export interface CategoryInfo {
  id: string;
  name: string;
  type: EntryType;
  emoji: string;
  color: string;
}

export interface LedgerEntry {
  id: string;
  title: string;
  merchant: string;
  counterpartyName?: string;
  note?: string;
  amount: number;
  currency: string;
  type: EntryType;
  categoryId: string;
  channel?: PaymentChannel;
  occurredAt: string;
  tags?: string[];
  linkedRefundEntryIds?: string[];
  locationInfo?: string;
  latitude?: number | null;
  longitude?: number | null;
  mood?: ExpenseMood;
  autoCaptured?: boolean;
  sourceLabel?: string;
  fundingAccount?: string;
  autoPostedAtMillis?: number;
  manualOverrideFields?: string[];
}

export interface BudgetEnvelope {
  id: string;
  categoryId: string;
  name: string;
  limitAmount: number;
  isOverall: boolean;
}

export interface SavingsGoal {
  id: string;
  name: string;
  targetAmount: number;
  currentAmount: number;
  targetDate?: string | null;
  note?: string;
}

export interface RecurringPlan {
  id: string;
  name: string;
  categoryId: string;
  amount: number;
  currency: string;
  billingDay: number;
  cycleMonths: number;
  active: boolean;
}

export interface AssetAccount {
  id: string;
  name: string;
  channel: PaymentChannel;
  initialBalance: number;
  note?: string;
}

export interface CategorizationRule {
  id: string;
  keyword: string;
  categoryId: string;
  tags?: string[];
  enabled: boolean;
}

export interface VaultSettings {
  userName?: string;
  currencyRates?: Record<string, number>;
  autoCurrencyRates?: Record<string, number>;
  autoRatesUpdatedAtMillis?: number;
  customCategories?: CustomCategory[];
  language?: "system" | "zh" | "en" | "ja";
  cloudSyncEnabled?: boolean;
  cloudServerUrl?: string;
  cloudVaultId?: string;
  cloudLastSyncedVersion?: number;
  cloudLastSyncedAtMillis?: number;
  [key: string]: unknown;
}

export interface LedgerBook {
  createdAt: string;
  updatedAt: string;
  entries: LedgerEntry[];
  periods?: Array<Record<string, unknown>>;
  aiMessages?: Array<Record<string, unknown>>;
  aiFocusEntryIds?: string[];
  merchantCategories?: Record<string, string>;
  budgets: BudgetEnvelope[];
  goals: SavingsGoal[];
  subscriptions: RecurringPlan[];
  settings: VaultSettings;
  assetAccounts: AssetAccount[];
  customRules?: CategorizationRule[];
  [key: string]: unknown;
}

export interface EncryptedBackupEnvelope {
  format: string;
  exportedAt: string;
  app: string;
  cipherText: string;
}

export const BUILTIN_CATEGORIES: CategoryInfo[] = [
  { id: "daily", name: "日常消费", type: "expense", emoji: "🛍️", color: "#4A78D0" },
  { id: "food", name: "餐饮", type: "expense", emoji: "🍜", color: "#E67E22" },
  { id: "housing", name: "住房", type: "expense", emoji: "🏠", color: "#5C6BC0" },
  { id: "mobility", name: "出行", type: "expense", emoji: "🚕", color: "#00897B" },
  { id: "shopping", name: "购物", type: "expense", emoji: "🛒", color: "#D81B60" },
  { id: "health", name: "健康", type: "expense", emoji: "🩺", color: "#2E7D32" },
  { id: "education", name: "学习", type: "expense", emoji: "📚", color: "#1E88E5" },
  { id: "family", name: "家庭", type: "expense", emoji: "🏡", color: "#8D6E63" },
  { id: "pets", name: "宠物", type: "expense", emoji: "🐾", color: "#FB8C00" },
  { id: "travel", name: "旅行", type: "expense", emoji: "✈️", color: "#00ACC1" },
  { id: "entertainment", name: "娱乐", type: "expense", emoji: "🎬", color: "#8E24AA" },
  { id: "digital", name: "数码服务", type: "expense", emoji: "💻", color: "#3949AB" },
  { id: "fitness", name: "运动", type: "expense", emoji: "🏃", color: "#43A047" },
  { id: "salary", name: "工资", type: "income", emoji: "💼", color: "#006E61" },
  { id: "bonus", name: "奖金", type: "income", emoji: "🎁", color: "#2E7D32" },
  { id: "freelance", name: "副业", type: "income", emoji: "⚡", color: "#00838F" },
  { id: "investment", name: "投资", type: "income", emoji: "📈", color: "#37474F" },
  { id: "transfer", name: "转账", type: "transfer", emoji: "🔁", color: "#303F9F" },
];

export interface CurrencyMeta {
  code: string;
  symbol: string;
  label: string;
  digits: number;
}

export const CURRENCIES: CurrencyMeta[] = [
  { code: "CNY", symbol: "¥", label: "人民币", digits: 2 },
  { code: "USD", symbol: "US$", label: "美元", digits: 2 },
  { code: "HKD", symbol: "HK$", label: "港币", digits: 2 },
  { code: "TWD", symbol: "NT$", label: "新台币", digits: 2 },
  { code: "MOP", symbol: "MOP$", label: "澳门元", digits: 2 },
  { code: "EUR", symbol: "€", label: "欧元", digits: 2 },
  { code: "GBP", symbol: "£", label: "英镑", digits: 2 },
  { code: "JPY", symbol: "¥", label: "日元", digits: 0 },
  { code: "KRW", symbol: "₩", label: "韩元", digits: 0 },
  { code: "SGD", symbol: "S$", label: "新加坡元", digits: 2 },
  { code: "AUD", symbol: "A$", label: "澳元", digits: 2 },
  { code: "CAD", symbol: "C$", label: "加元", digits: 2 },
  { code: "THB", symbol: "฿", label: "泰铢", digits: 2 },
];

export const MOODS: Array<{ id: ExpenseMood; label: string; emoji: string }> = [
  { id: "none", label: "平常", emoji: "😐" },
  { id: "happy", label: "开心庆祝", emoji: "🎉" },
  { id: "tired", label: "疲惫犒劳", emoji: "☕" },
  { id: "chill", label: "平静松弛", emoji: "🧘" },
  { id: "angry", label: "冲动解压", emoji: "😡" },
  { id: "sad", label: "emo抚慰", emoji: "🌧️" },
];

export function argbToHex(colorHex: number): string {
  const rgb = colorHex & 0x00ffffff;
  return "#" + rgb.toString(16).padStart(6, "0");
}

export function allCategories(settings?: VaultSettings): CategoryInfo[] {
  const custom = (settings?.customCategories || [])
    .filter((c) => c.name?.trim())
    .map((c) => ({
      id: c.id,
      name: c.name.trim(),
      type: c.type || "expense",
      emoji: c.emoji?.trim() || "🏷️",
      color: argbToHex(c.colorHex || 0xff00897b),
    }));
  return [...BUILTIN_CATEGORIES, ...custom];
}

export function categoryById(id: string, settings?: VaultSettings): CategoryInfo {
  const all = allCategories(settings);
  return all.find((c) => c.id === id) || all[0];
}

export function currencyMeta(code?: string): CurrencyMeta {
  const norm = (code || "CNY").trim().toUpperCase();
  return CURRENCIES.find((c) => c.code === norm) || { code: norm, symbol: `${norm} `, label: norm, digits: 2 };
}

export function formatMoney(amount: number, currency = "CNY", masked = false): string {
  const meta = currencyMeta(currency);
  if (masked) return `${meta.symbol}••••`;
  const sign = amount < 0 ? "-" : "";
  const formatted = Math.abs(amount).toLocaleString("zh-CN", {
    minimumFractionDigits: meta.digits,
    maximumFractionDigits: meta.digits,
  });
  return `${sign}${meta.symbol}${formatted}`;
}

export function rateToCny(settings: VaultSettings | undefined, currencyCode: string): number | null {
  const code = (currencyCode || "CNY").trim().toUpperCase();
  if (!code || code === "CNY") return 1;
  const manual = settings?.currencyRates?.[code];
  if (typeof manual === "number" && manual > 0) return manual;
  const auto = settings?.autoCurrencyRates?.[code];
  if (typeof auto === "number" && auto > 0) return auto;
  return null;
}

export function entryAmountInCny(entry: LedgerEntry, settings?: VaultSettings): number {
  const rate = rateToCny(settings, entry.currency);
  return rate === null ? entry.amount : entry.amount * rate;
}

export function createEmptyBook(): LedgerBook {
  const now = new Date().toISOString();
  return {
    createdAt: now,
    updatedAt: now,
    entries: [],
    budgets: [],
    goals: [],
    subscriptions: [],
    assetAccounts: [],
    customRules: [],
    settings: {
      userName: "知账用户",
      currencyRates: {},
      autoCurrencyRates: {},
      customCategories: [],
      language: "zh",
    },
  };
}

export type WebLang = "zh" | "en" | "ja";

export function t(lang: WebLang, zh: string, en: string, ja: string): string {
  if (lang === "en") return en;
  if (lang === "ja") return ja;
  return zh;
}

export const CATEGORY_LABELS: Record<string, { en: string; ja: string }> = {
  daily: { en: "Daily", ja: "日用" },
  food: { en: "Dining", ja: "食事" },
  housing: { en: "Housing", ja: "住居" },
  mobility: { en: "Transit", ja: "交通" },
  shopping: { en: "Shopping", ja: "買い物" },
  health: { en: "Health", ja: "医療" },
  education: { en: "Study", ja: "学習" },
  family: { en: "Family", ja: "家族" },
  pets: { en: "Pets", ja: "ペット" },
  travel: { en: "Travel", ja: "旅行" },
  entertainment: { en: "Fun", ja: "娯楽" },
  digital: { en: "Digital", ja: "デジタル" },
  fitness: { en: "Fitness", ja: "運動" },
  salary: { en: "Salary", ja: "給与" },
  bonus: { en: "Bonus", ja: "賞与" },
  freelance: { en: "Side Job", ja: "副業" },
  investment: { en: "Invest", ja: "投資" },
  transfer: { en: "Transfer", ja: "振替" },
};

export function categoryLabel(lang: WebLang, id: string, zhName: string): string {
  if (lang === "zh") return zhName;
  const hit = CATEGORY_LABELS[id];
  if (!hit) return zhName;
  return lang === "en" ? hit.en : hit.ja;
}

part of 'app.dart';

/// 币种。
///
/// 之前的版本把一切都当人民币：USD 12.00 会被记成 ¥12.00，总额也算错。
/// 现在币种从通知原文里认出来（见 Kotlin 的 MoneyParser），一路带到账本：
/// 记账、展示、统计都按币种分开，只有明确设置了汇率才折算。
class Currency {
  const Currency(this.code, this.symbol, this.label, this.decimalDigits);

  /// ISO 4217 代码，例如 CNY / USD / HKD。
  final String code;

  /// 显示用的符号，例如 ¥ / US$ / HK$。
  final String symbol;

  /// 中文名，例如 人民币 / 美元 / 港币。
  final String label;

  /// 小数位（日元、韩元是 0）。
  final int decimalDigits;

  static const cny = Currency('CNY', '¥', '人民币', 2);
  static const usd = Currency('USD', 'US\$', '美元', 2);
  static const hkd = Currency('HKD', 'HK\$', '港币', 2);
  static const twd = Currency('TWD', 'NT\$', '新台币', 2);
  static const mop = Currency('MOP', 'MOP\$', '澳门元', 2);
  static const eur = Currency('EUR', '€', '欧元', 2);
  static const gbp = Currency('GBP', '£', '英镑', 2);
  static const jpy = Currency('JPY', '¥', '日元', 0);
  static const krw = Currency('KRW', '₩', '韩元', 0);
  static const sgd = Currency('SGD', 'S\$', '新加坡元', 2);
  static const aud = Currency('AUD', 'A\$', '澳元', 2);
  static const cad = Currency('CAD', 'C\$', '加元', 2);
  static const nzd = Currency('NZD', 'NZ\$', '新西兰元', 2);
  static const thb = Currency('THB', '฿', '泰铢', 2);
  static const inr = Currency('INR', '₹', '印度卢比', 2);
  static const rub = Currency('RUB', '₽', '卢布', 2);
  static const chf = Currency('CHF', 'CHF ', '瑞士法郎', 2);
  static const aed = Currency('AED', 'AED ', '迪拉姆', 2);
  static const myr = Currency('MYR', 'RM ', '林吉特', 2);
  static const php = Currency('PHP', '₱', '比索', 2);
  static const vnd = Currency('VND', '₫', '越南盾', 0);
  static const idr = Currency('IDR', 'Rp ', '印尼盾', 0);

  static const catalog = <Currency>[
    cny,
    usd,
    hkd,
    twd,
    mop,
    eur,
    gbp,
    jpy,
    krw,
    sgd,
    aud,
    cad,
    nzd,
    thb,
    inr,
    rub,
    chf,
    aed,
    myr,
    php,
    vnd,
    idr,
  ];

  /// 认不出的代码也照样能记账，只是没有漂亮符号。
  static Currency of(String? code) {
    final normalized = (code ?? 'CNY').trim().toUpperCase();
    for (final item in catalog) {
      if (item.code == normalized) return item;
    }
    final safe = normalized.isEmpty ? 'CNY' : normalized;
    return Currency(safe, '$safe ', safe, 2);
  }

  bool get isPrimary => code == 'CNY';

  bool get isKnown {
    for (final item in catalog) {
      if (item.code == code) return true;
    }
    return false;
  }

  String format(num amount, {bool signed = false, bool masked = false}) {
    if (masked) return signed ? '$symbol••••' : '••••';
    final pattern = decimalDigits == 0 ? '#,##0' : '#,##0.00';
    final body = NumberFormat(pattern, 'zh_CN').format(amount.abs());
    final text = '$symbol$body';
    if (!signed) return amount < 0 ? '-$text' : text;
    if (amount > 0) return '+$text';
    if (amount < 0) return '-$text';
    return text;
  }

  @override
  bool operator ==(Object other) => other is Currency && other.code == code;

  @override
  int get hashCode => code.hashCode;

  @override
  String toString() => code;
}

/// 汇率：1 单位外币 = 多少人民币。用户自己填，没填就不折算（也不假装算对）。
double? currencyRateToCny(VaultSettings settings, Currency currency) {
  if (currency.isPrimary) return 1;
  final rate = settings.currencyRates[currency.code];
  if (rate == null || rate <= 0) return null;
  return rate;
}

/// 一笔账折成人民币后的金额。没设汇率的外币返回 null —— 宁可不算，也别算错。
double? entryAmountInCny(LedgerEntry entry, VaultSettings settings) {
  final rate = currencyRateToCny(settings, entry.currency);
  if (rate == null) return null;
  return entry.amount * rate;
}

/// 按币种汇总（不做折算），用来在界面上如实说明"还有这些外币"。
Map<Currency, double> sumByCurrency(
  Iterable<LedgerEntry> entries, {
  EntryType? type,
}) {
  final sums = <Currency, double>{};
  for (final entry in entries) {
    if (type != null && entry.type != type) continue;
    if (entry.type == EntryType.transfer) continue;
    sums[entry.currency] = (sums[entry.currency] ?? 0) + entry.amount;
  }
  return sums;
}

/// 没有设置汇率的外币（这些金额不会进人民币总额，界面要说明）。
List<Currency> unconvertedCurrencies(
  Iterable<LedgerEntry> entries,
  VaultSettings settings,
) {
  final missing = <Currency>{};
  for (final entry in entries) {
    if (entry.type == EntryType.transfer) continue;
    if (currencyRateToCny(settings, entry.currency) == null) {
      missing.add(entry.currency);
    }
  }
  return missing.toList();
}

/// 一句话说明外币情况，例如："另有 2 笔外币：US$35.00、HK$120.00（未折算）"。
String foreignCurrencyNote(
  Iterable<LedgerEntry> entries,
  VaultSettings settings, {
  bool masked = false,
}) {
  final sums = sumByCurrency(entries);
  final parts = <String>[];
  for (final entry in sums.entries) {
    if (entry.key.isPrimary) continue;
    parts.add(entry.key.format(entry.value, masked: masked));
  }
  if (parts.isEmpty) return '';
  final pending = unconvertedCurrencies(entries, settings)
      .where((item) => !item.isPrimary)
      .map((item) => item.label)
      .toList();
  final suffix = pending.isEmpty ? '已按设置的汇率折算' : '未折算：${pending.join('、')}';
  return '另有 ${parts.join('、')} · $suffix';
}

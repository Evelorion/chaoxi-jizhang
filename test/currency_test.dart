import 'package:flutter_test/flutter_test.dart';
import 'package:jier/src/app.dart';

LedgerEntry _entry({
  required double amount,
  Currency currency = Currency.cny,
  EntryType type = EntryType.expense,
  String id = 'e1',
  DateTime? occurredAt,
}) {
  return LedgerEntry(
    id: id,
    title: '测试流水',
    merchant: '测试商户',
    note: '',
    amount: amount,
    currency: currency,
    type: type,
    categoryId: 'daily',
    channel: PaymentChannel.wechatPay,
    occurredAt: occurredAt ?? DateTime(2026, 3, 5, 12),
    autoCaptured: true,
    sourceLabel: '微信',
  );
}

LedgerBook _bookWith(List<LedgerEntry> entries, {Map<String, double> rates = const {}}) {
  final base = LedgerBook.empty(false);
  return base.copyWith(
    entries: entries,
    settings: base.settings.copyWith(currencyRates: rates),
  );
}

void main() {
  test('legacy entry json without currency is treated as CNY', () {
    final legacy = {
      'id': 'a',
      'title': '旧账单',
      'merchant': '小店',
      'note': '',
      'amount': 12.5,
      'type': 'expense',
      'categoryId': 'daily',
      'channel': 'wechatPay',
      'occurredAt': '2025-01-01T12:00:00.000',
      'tags': <String>[],
      'autoCaptured': false,
      'sourceLabel': '',
    };
    final entry = LedgerEntry.fromJson(legacy);
    expect(entry.currency, Currency.cny);
    expect(entry.amount, 12.5);
  });

  test('entry json keeps the original currency', () {
    final entry = _entry(amount: 12.34, currency: Currency.usd);
    final restored = LedgerEntry.fromJson(entry.toJson());
    expect(restored.currency, Currency.usd);
    expect(restored.currency.code, 'USD');
    expect(restored.currency.symbol, r'US$');
  });

  test('unsupported currency code still round-trips', () {
    final currency = Currency.of('xyz');
    expect(currency.code, 'XYZ');
    final restored = Currency.of(currency.code);
    expect(restored.code, 'XYZ');
  });

  test('month expense ignores foreign amounts without a rate', () {
    final book = _bookWith([
      _entry(amount: 100, id: 'cny'),
      _entry(amount: 35, currency: Currency.usd, id: 'usd'),
    ]);
    // 没设汇率：US$35 不会冒充 ¥35。
    expect(monthExpenseTotal(book, DateTime(2026, 3, 15)), 100);
    expect(foreignCurrencyNote(book.entries, book.settings), contains(r'US$35.00'));
    expect(foreignCurrencyNote(book.entries, book.settings), contains('未折算'));
  });

  test('month expense converts foreign amounts when a rate is set', () {
    final book = _bookWith(
      [_entry(amount: 100, id: 'cny'), _entry(amount: 10, currency: Currency.usd, id: 'usd')],
      rates: {'USD': 7.2},
    );
    expect(monthExpenseTotal(book, DateTime(2026, 3, 15)), 172);
    expect(foreignCurrencyNote(book.entries, book.settings), contains('已按设置的汇率折算'));
  });

  test('income totals follow the same currency rules', () {
    final book = _bookWith([
      _entry(amount: 500, type: EntryType.income, id: 'salary'),
      _entry(amount: 20, currency: Currency.hkd, type: EntryType.income, id: 'hkd'),
    ], rates: {'HKD': 0.92});
    expect(monthIncomeTotal(book, DateTime(2026, 3, 15)), 518.4);
  });

  test('currency formatting uses the right symbol and decimals', () {
    expect(Currency.cny.format(12.3), '¥12.30');
    expect(Currency.usd.format(12.3), r'US$12.30');
    expect(Currency.jpy.format(1200), '¥1,200');
    expect(Currency.usd.format(-12.3, signed: true), r'-US$12.30');
    expect(Currency.usd.format(12.3, signed: true), r'+US$12.30');
  });

  test('mixed currencies are never merged by amount alone', () {
    final entry = _entry(amount: 5, id: 'cny5');
    final capture = AutoCaptureRecord(
      id: 'c1',
      title: '微信付款',
      merchant: '未识别商户',
      rawBody: 'Charged \$5.00',
      scenario: 'merchantPayment',
      detailSummary: '',
      amount: 5,
      currency: Currency.usd,
      entryType: EntryType.expense,
      channel: PaymentChannel.wechatPay,
      source: CaptureSource.wechat,
      capturedAt: DateTime(2026, 3, 5, 4),
      postedAtMillis: DateTime(2026, 3, 5, 12).millisecondsSinceEpoch,
      confidence: 0.9,
      defaultCategoryId: 'daily',
      profileId: 0,
      mergeKey: 'same',
      relatedSources: const [],
    );
    expect(captureCorrelationScore(entry, capture), 0);
  });
}

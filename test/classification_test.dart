import 'package:flutter_test/flutter_test.dart';
import 'package:jier/src/app.dart';

AutoCaptureRecord _capture({
  String merchant = '瑞幸咖啡',
  String title = '微信付款',
  String raw = '付款成功 ￥19.90',
  String itemName = '',
  EntryType type = EntryType.expense,
}) {
  return AutoCaptureRecord(
    id: 'c1',
    title: title,
    merchant: merchant,
    itemName: itemName,
    rawBody: raw,
    scenario: 'merchantPayment',
    detailSummary: '来源：微信\n商户：$merchant',
    amount: 19.9,
    entryType: type,
    channel: PaymentChannel.wechatPay,
    source: CaptureSource.wechat,
    capturedAt: DateTime(2026, 3, 5, 12),
    postedAtMillis: DateTime(2026, 3, 5, 12).millisecondsSinceEpoch,
    confidence: 0.9,
    defaultCategoryId: 'daily',
    profileId: 0,
    mergeKey: 'm-luckin',
    relatedSources: const [],
  );
}

LedgerBook _book() {
  final base = LedgerBook.empty(false);
  return base.copyWith(
    customRules: [
      CategorizationRule(
        id: 'r1',
        pattern: '瑞幸',
        categoryId: 'food',
        autoTags: const ['咖啡'],
      ),
      CategorizationRule(
        id: 'r2',
        pattern: '手机壳',
        categoryId: 'shopping',
        autoTags: const ['配件'],
      ),
    ],
  );
}

AiCaptureFields _ai(String categoryId, {double confidence = 0.9}) {
  return AiCaptureFields(
    categoryId: categoryId,
    title: '瑞幸 拿铁',
    merchant: '瑞幸咖啡',
    counterparty: '',
    tags: const ['咖啡'],
    categoryConfidence: confidence,
  );
}

void main() {
  test('rules run first and are readable', () {
    final book = _book();
    final verdict = ruleVerdictForCapture(book, _capture());
    expect(verdict.categoryId, 'food');
    expect(verdict.pattern, '瑞幸');
    expect(verdict.fromUserRule, isTrue);
    expect(verdict.tags, contains('咖啡'));
  });

  test('rule matches product name from a shopping notification', () {
    final book = _book();
    final verdict = ruleVerdictForCapture(
      book,
      _capture(merchant: '山野杂货店', itemName: '手机壳'),
    );
    expect(verdict.categoryId, 'shopping');
    expect(verdict.pattern, '手机壳');
  });

  test('AI is the final judge and can correct a rule', () {
    final book = _book();
    final capture = _capture();
    final classification = resolveCaptureClassification(
      book: book,
      capture: capture,
      rule: ruleVerdictForCapture(book, capture),
      aiFields: _ai('digital'),
    );
    expect(classification.categoryId, 'digital');
    expect(classification.source, CaptureClassifySource.ai);
    expect(classification.aiOverrodeRule, isTrue);
    expect(classification.reasonLabel, contains('AI 纠正'));
  });

  test('AI agreeing with the rule is not flagged as a correction', () {
    final book = _book();
    final capture = _capture();
    final classification = resolveCaptureClassification(
      book: book,
      capture: capture,
      rule: ruleVerdictForCapture(book, capture),
      aiFields: _ai('food'),
    );
    expect(classification.categoryId, 'food');
    expect(classification.aiOverrodeRule, isFalse);
    expect(classification.needsReview, isFalse);
  });

  test('low AI confidence still asks for review', () {
    final book = _book();
    final capture = _capture();
    final classification = resolveCaptureClassification(
      book: book,
      capture: capture,
      rule: ruleVerdictForCapture(book, capture),
      aiFields: _ai('food', confidence: 0.4),
    );
    expect(classification.needsReview, isTrue);
  });

  test('when AI has no answer, the cached verdict is kept', () {
    final book = _book();
    final capture = _capture();
    final classification = resolveCaptureClassification(
      book: book,
      capture: capture,
      rule: ruleVerdictForCapture(book, capture),
      hintCategoryId: 'food',
    );
    expect(classification.categoryId, 'food');
    expect(classification.source, CaptureClassifySource.cached);
    expect(classification.needsReview, isFalse);
  });

  test('with no AI and no history, the rule verdict is used and flagged', () {
    final book = _book();
    final capture = _capture();
    final classification = resolveCaptureClassification(
      book: book,
      capture: capture,
      rule: ruleVerdictForCapture(book, capture),
    );
    expect(classification.categoryId, 'food');
    expect(classification.source, CaptureClassifySource.rule);
    expect(classification.needsReview, isTrue);
  });

  test('transfers never go through the model', () {
    final book = _book();
    final capture = _capture(type: EntryType.transfer);
    final classification = resolveCaptureClassification(
      book: book,
      capture: capture,
      rule: ruleVerdictForCapture(book, capture),
    );
    expect(classification.categoryId, 'transfer');
    expect(classification.source, CaptureClassifySource.transfer);
    expect(classification.needsReview, isFalse);
  });
}

part of 'app.dart';

/// 一条"通知来源"：认识的 App、或者用户确认过的陌生 App。
class NotificationSourceInfo {
  const NotificationSourceInfo({
    required this.packageName,
    required this.label,
    required this.source,
    required this.known,
    required this.trusted,
    required this.enabled,
    required this.capturedCount,
    required this.lastSeenMillis,
  });

  final String packageName;
  final String label;
  final String source;
  final bool known;
  final bool trusted;
  final bool enabled;
  final int capturedCount;
  final int lastSeenMillis;

  factory NotificationSourceInfo.fromMap(Map<dynamic, dynamic> map) =>
      NotificationSourceInfo(
        packageName: map['packageName'] as String? ?? '',
        label: map['label'] as String? ?? '',
        source: map['source'] as String? ?? 'otherPay',
        known: map['known'] as bool? ?? false,
        trusted: map['trusted'] as bool? ?? false,
        enabled: map['enabled'] as bool? ?? true,
        capturedCount: (map['capturedCount'] as num?)?.toInt() ?? 0,
        lastSeenMillis: (map['lastSeenMillis'] as num?)?.toInt() ?? 0,
      );

  NotificationSourceInfo copyWith({bool? enabled}) => NotificationSourceInfo(
    packageName: packageName,
    label: label,
    source: source,
    known: known,
    trusted: trusted,
    enabled: enabled ?? this.enabled,
    capturedCount: capturedCount,
    lastSeenMillis: lastSeenMillis,
  );
}

/// 通知来源管理。
///
/// 之前"通知抓不全"很大一部分原因是：只有十几个写死的包名会被读取。
/// 现在列表里能看到**所有**被识别到的来源，包括新装的银行 App、
/// 云闪付、PayPal 之类；点一下开关就能决定要不要让它参与记账。
class NotificationSourcesPage extends StatefulWidget {
  const NotificationSourcesPage({super.key});

  @override
  State<NotificationSourcesPage> createState() => _NotificationSourcesPageState();
}

class _NotificationSourcesPageState extends State<NotificationSourcesPage> {
  static const _bridge = AndroidAutoCaptureBridge();
  List<NotificationSourceInfo> _sources = const [];
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load() async {
    try {
      final sources = await _bridge.fetchNotificationSources();
      if (mounted) {
        setState(() {
          _sources = sources;
          _loading = false;
        });
      }
    } catch (_) {
      if (mounted) setState(() => _loading = false);
    }
  }

  Future<void> _toggle(NotificationSourceInfo source, bool enabled) async {
    setState(() {
      _sources = [
        for (final item in _sources)
          item.packageName == source.packageName
              ? item.copyWith(enabled: enabled)
              : item,
      ];
    });
    try {
      final updated = await _bridge.setNotificationSourceEnabled(
        source.packageName,
        enabled,
      );
      if (mounted && updated.isNotEmpty) {
        setState(() => _sources = updated);
      }
    } catch (_) {
      await _load();
    }
  }

  @override
  Widget build(BuildContext context) {
    final known = _sources.where((item) => item.known).toList()
      ..sort((a, b) => a.label.compareTo(b.label));
    final strangers = _sources.where((item) => !item.known).toList()
      ..sort((a, b) => b.lastSeenMillis.compareTo(a.lastSeenMillis));

    return Scaffold(
      appBar: AppBar(title: const Text('通知来源')),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : ListView(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 40),
              children: [
                _GlassCard(
                  child: Text(
                    '这里是应用能读取的通知来源。\n'
                    '· 认识的银行 / 钱包 / 电商会自动参与记账；\n'
                    '· 陌生应用只在你确认后才长期启用，'
                    '但"看起来像一笔钱"的通知会先收下来，不会默默丢掉。',
                    style: GoogleFonts.plusJakartaSans(
                      height: 1.5,
                      color: const Color(0xFF4B5A72),
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                if (strangers.isNotEmpty) ...[
                  _SectionHeader(title: '新发现的来源', actionLabel: '', onTap: null),
                  const SizedBox(height: 8),
                  for (final source in strangers)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 10),
                      child: _GlassCard(
                        child: SwitchListTile(
                          contentPadding: EdgeInsets.zero,
                          value: source.enabled,
                          title: Text(source.label),
                          subtitle: Text(
                            '${source.packageName}｜已识别 ${source.capturedCount} 条通知',
                            style: const TextStyle(fontSize: 12),
                          ),
                          onChanged: (value) => _toggle(source, value),
                        ),
                      ),
                    ),
                  const SizedBox(height: 12),
                ],
                _SectionHeader(
                  title: '已登记来源',
                  actionLabel: '',
                  onTap: null,
                ),
                const SizedBox(height: 8),
                for (final source in known)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: _GlassCard(
                      child: SwitchListTile(
                        contentPadding: EdgeInsets.zero,
                        value: source.enabled,
                        title: Text(source.label),
                        subtitle: Text(
                          source.capturedCount > 0
                              ? '${source.packageName}｜已识别 ${source.capturedCount} 条'
                              : source.packageName,
                          style: const TextStyle(fontSize: 12),
                        ),
                        onChanged: (value) => _toggle(source, value),
                      ),
                    ),
                  ),
              ],
            ),
    );
  }
}

/// 汇率设置：只有你亲手填了汇率，外币才会折算进人民币总额。
class CurrencyRatesPage extends ConsumerStatefulWidget {
  const CurrencyRatesPage({required this.book, super.key});

  final LedgerBook book;

  @override
  ConsumerState<CurrencyRatesPage> createState() => _CurrencyRatesPageState();
}

class _CurrencyRatesPageState extends ConsumerState<CurrencyRatesPage> {
  late final Map<String, TextEditingController> _controllers = {};
  final Map<String, double> _rates = {};

  @override
  void initState() {
    super.initState();
    _rates.addAll(widget.book.settings.currencyRates);
    for (final entry in _rates.entries) {
      _controllers[entry.key] = TextEditingController(
        text: entry.value.toString(),
      );
    }
  }

  @override
  void dispose() {
    for (final controller in _controllers.values) {
      controller.dispose();
    }
    super.dispose();
  }

  List<Currency> get _currencies {
    final used = widget.book.entries.map((entry) => entry.currency).toSet();
    return <Currency>{...used, ...Currency.catalog}.toList()
      ..sort((a, b) => a.code.compareTo(b.code));
  }

  Future<void> _save() async {
    await ref
        .read(ledgerControllerProvider.notifier)
        .updateSettings(
          widget.book.settings.copyWith(currencyRates: {..._rates}),
        );
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('汇率已保存。没填汇率的外币不会折算进总额。')),
    );
  }

  @override
  Widget build(BuildContext context) {
    final currencies = _currencies;
    return Scaffold(
      appBar: AppBar(
        title: const Text('货币与汇率'),
        actions: [TextButton(onPressed: _save, child: const Text('保存'))],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 40),
        children: [
          _GlassCard(
            child: Text(
              '账本会按通知原文记下真实币种：US\$12.34 就是美元，不会当成 ¥12.34。\n\n'
              '下面是折成人民币的汇率（1 单位外币 = 多少人民币）。'
              '留空表示不折算：总额里不会包含这笔外币，但流水本身照常显示。',
              style: GoogleFonts.plusJakartaSans(
                height: 1.5,
                color: const Color(0xFF4B5A72),
              ),
            ),
          ),
          const SizedBox(height: 12),
          for (final currency in currencies)
            if (!currency.isPrimary)
              Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: _GlassCard(
                  child: Row(
                    children: [
                      Expanded(
                        child: Text(
                          '1 ${currency.code} = ? CNY',
                          style: GoogleFonts.plusJakartaSans(
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                      SizedBox(
                        width: 120,
                        child: TextField(
                          keyboardType: const TextInputType.numberWithOptions(
                            decimal: true,
                          ),
                          decoration: const InputDecoration(
                            isDense: true,
                            hintText: '例如 7.15',
                          ),
                          controller: _controllers.putIfAbsent(
                            currency.code,
                            () => TextEditingController(),
                          ),
                          onChanged: (value) {
                            final parsed = double.tryParse(value.trim());
                            if (parsed == null || parsed <= 0) {
                              _rates.remove(currency.code);
                            } else {
                              _rates[currency.code] = parsed;
                            }
                          },
                        ),
                      ),
                    ],
                  ),
                ),
              ),
        ],
      ),
    );
  }
}

/// 后台能不能整理账单，很多时候取决于系统的省电策略。
/// 这里把话说清楚，并提供直达系统设置的按钮。
class BackgroundDurabilityCard extends ConsumerWidget {
  const BackgroundDurabilityCard({required this.book, super.key});

  final LedgerBook book;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final pending = ref.watch(ledgerControllerProvider).pendingCaptures;
    return _GlassCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.battery_saver_rounded, color: Color(0xFF2E7D32)),
              const SizedBox(width: 8),
              Text(
                '后台整理账单',
                style: GoogleFonts.plusJakartaSans(fontWeight: FontWeight.w700),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Text(
            pending > 0
                ? '还有 $pending 条通知等着整理。切到后台、锁屏后仍会继续，'
                      '但如果系统把进程冻结了，就会停在这里。'
                : '队列已清空。新的支付通知会先存原文，等下次打开时整理。',
            style: GoogleFonts.plusJakartaSans(
              height: 1.5,
              color: const Color(0xFF5A6A80),
            ),
          ),
          const SizedBox(height: 6),
          Text(
            '系统省电策略（尤其国产 ROM）会冻结后台进程；'
            '把它加入"不限制"名单后，后台整理会稳很多。',
            style: GoogleFonts.plusJakartaSans(
              fontSize: 12,
              height: 1.5,
              color: const Color(0xFF7A869C),
            ),
          ),
          const SizedBox(height: 10),
          Row(
            children: [
              OutlinedButton.icon(
                onPressed: () => const AndroidAutoCaptureBridge()
                    .openBatteryOptimizationSettings(),
                icon: const Icon(Icons.settings_power_rounded),
                label: const Text('去设置省电名单'),
              ),
              const SizedBox(width: 8),
              TextButton.icon(
                onPressed: () => ref
                    .read(ledgerControllerProvider.notifier)
                    .syncAutoCapturedEntries(),
                icon: const Icon(Icons.play_arrow_rounded),
                label: const Text('现在整理'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

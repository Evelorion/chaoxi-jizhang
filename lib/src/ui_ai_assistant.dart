part of 'app.dart';

/// AI 今天替你做了什么 —— 一句话复盘（规则生成，不依赖模型是否已装）。
String aiDailyBrief(LedgerBook book) {
  final now = DateTime.now();
  final monthExpense = monthExpenseTotal(book, now);
  final lastMonth = DateTime(now.year, now.month - 1, 1);
  final lastMonthExpense = monthExpenseTotal(book, lastMonth);
  final autoCount = book.entries
      .where(
        (entry) =>
            entry.autoCaptured &&
            entry.occurredAt.year == now.year &&
            entry.occurredAt.month == now.month,
      )
      .length;
  final reviewCount = book.entries
      .where(
        (entry) => entry.autoCaptured && entry.tags.contains(_needsReviewTag),
      )
      .length;
  final stats = book.capturePathStats;
  final total = (stats['template'] ?? 0) + (stats['cache'] ?? 0) + (stats['ai'] ?? 0);

  final parts = <String>[];
  if (monthExpense > 0) {
    final delta = monthExpense - lastMonthExpense;
    if (lastMonthExpense > 0 && delta.abs() > lastMonthExpense * 0.1) {
      parts.add(
        delta > 0
            ? '本月比上月多花 ¥${delta.toStringAsFixed(0)}'
            : '本月比上月少花 ¥${delta.abs().toStringAsFixed(0)}',
      );
    } else {
      parts.add('本月支出 ¥${monthExpense.toStringAsFixed(0)}');
    }
  }
  if (autoCount > 0) parts.add('AI 整理 $autoCount 笔');
  if (reviewCount > 0) parts.add('$reviewCount 笔待你确认');
  if (total > 0) {
    final saved = ((stats['template'] ?? 0) + (stats['cache'] ?? 0)) * 100 ~/ total;
    parts.add('不用模型 $saved%');
  }
  if (parts.isEmpty) {
    return '还没有流水。收到第一笔支付通知后，我会自动把它整理成账单。';
  }
  return parts.join(' · ');
}

/// 首页的 AI 卡片：把"AI 在干什么"摆到台面上，
/// 而不是只藏在设置里的一个百分比。
class AiAssistantCard extends ConsumerStatefulWidget {
  const AiAssistantCard({
    required this.book,
    required this.viewState,
    super.key,
  });

  final LedgerBook book;
  final LedgerViewState viewState;

  @override
  ConsumerState<AiAssistantCard> createState() => _AiAssistantCardState();
}

class _AiAssistantCardState extends ConsumerState<AiAssistantCard> {
  @override
  Widget build(BuildContext context) {
    final book = widget.book;
    final reviewCount = book.entries
        .where(
          (entry) => entry.autoCaptured && entry.tags.contains(_needsReviewTag),
        )
        .length;
    final model = _selectedLocalAiModel(book.settings);

    return _GlassCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.all(8),
                decoration: BoxDecoration(
                  gradient: const LinearGradient(
                    colors: [Color(0xFF5C6BC0), Color(0xFF26A69A)],
                  ),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: const Icon(
                  Icons.auto_awesome_rounded,
                  color: Colors.white,
                  size: 20,
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '本地 AI 助手',
                      style: GoogleFonts.spaceGrotesk(
                        fontSize: 16,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                    Text(
                      '在手机上跑，账单不出设备',
                      style: GoogleFonts.plusJakartaSans(
                        fontSize: 11,
                        color: const Color(0xFF7A869C),
                      ),
                    ),
                  ],
                ),
              ),
              _AiModelBadge(model: model),
            ],
          ),
          const SizedBox(height: 12),
          Text(
            aiDailyBrief(book),
            style: GoogleFonts.plusJakartaSans(
              height: 1.5,
              color: const Color(0xFF3F4E66),
            ),
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilledButton.tonalIcon(
                onPressed: () => Navigator.of(context).push(
                  MaterialPageRoute<void>(
                    builder: (_) => const LocalAiChatPage(),
                  ),
                ),
                icon: const Icon(Icons.chat_bubble_outline_rounded, size: 18),
                label: const Text('问 AI 一句'),
              ),
              OutlinedButton.icon(
                onPressed: () => Navigator.of(context).push(
                  MaterialPageRoute<void>(
                    builder: (_) => const LocalAiChatPage(startListening: true),
                  ),
                ),
                icon: const Icon(Icons.mic_rounded, size: 18),
                label: const Text('说一句'),
              ),
              if (reviewCount > 0)
                ActionChip(
                  avatar: const Icon(Icons.rate_review_outlined, size: 16),
                  label: Text('$reviewCount 笔待确认'),
                  onPressed: () => Navigator.of(context).push(
                    MaterialPageRoute<void>(
                      builder: (_) => const NeedsReviewPage(),
                    ),
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }
}

/// 模型状态小徽章：装了什么、能不能在这台手机上跑。
class _AiModelBadge extends StatefulWidget {
  const _AiModelBadge({required this.model});

  final LocalAiModel model;

  @override
  State<_AiModelBadge> createState() => _AiModelBadgeState();
}

class _AiModelBadgeState extends State<_AiModelBadge> {
  bool? _installed;

  @override
  void initState() {
    super.initState();
    unawaited(_check());
  }

  Future<void> _check() async {
    final installed = await _isInstalled(widget.model);
    if (mounted) setState(() => _installed = installed);
  }

  @override
  Widget build(BuildContext context) {
    final installed = _installed;
    final supported = localAiInferenceSupported;
    final label = !supported
        ? '设备不支持'
        : installed == null
        ? '检查中'
        : installed
        ? widget.model.name
        : '未安装模型';
    final color = !supported
        ? const Color(0xFFC44536)
        : installed == true
        ? const Color(0xFF0FA968)
        : const Color(0xFFE08A00);
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(999),
      ),
      child: Text(
        label,
        style: GoogleFonts.plusJakartaSans(
          fontSize: 11,
          fontWeight: FontWeight.w700,
          color: color,
        ),
      ),
    );
  }
}

/// 「待确认」流水：AI 没把握、需要你看一眼的那些。
class NeedsReviewPage extends ConsumerWidget {
  const NeedsReviewPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(ledgerControllerProvider);
    final book = state.book;
    final entries = (book?.entries ?? const <LedgerEntry>[])
        .where(
          (entry) => entry.autoCaptured && entry.tags.contains(_needsReviewTag),
        )
        .toList();

    return Scaffold(
      appBar: AppBar(title: const Text('待确认流水')),
      body: entries.isEmpty
          ? const Center(child: Text('没有待确认的流水，AI 的判断都有把握。'))
          : ListView.separated(
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 40),
              itemCount: entries.length,
              separatorBuilder: (_, _) => const SizedBox(height: 10),
              itemBuilder: (context, index) => _EntryTile(
                entry: entries[index],
                viewState: state,
                onTap: () => showEntrySheet(
                  context,
                  ref,
                  initialEntry: entries[index],
                ),
              ),
            ),
    );
  }
}

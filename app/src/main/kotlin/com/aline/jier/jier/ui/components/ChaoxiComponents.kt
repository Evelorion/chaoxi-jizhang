package com.aline.jier.jier.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.localizedLabel
import com.aline.jier.jier.model.localizedName
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.expenseColor
import com.aline.jier.jier.ui.theme.incomeColor
import com.aline.jier.jier.ui.theme.isAppInDarkTheme
import com.aline.jier.jier.ui.theme.tabular
import com.aline.jier.jier.ui.theme.transferColor
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.sqrt

enum class ChaoxiTab(val label: String, val icon: ImageVector) {
    Home("总览", Icons.Default.Home),
    Transactions("流水", Icons.AutoMirrored.Filled.ReceiptLong),
    AskAi("问 AI", Icons.Default.AutoAwesome),
    Plan("计划", Icons.Default.CalendarMonth),
    Insights("洞察", Icons.Default.Insights),
}

@Composable
fun ChaoxiTab.localizedLabel(): String = when (this) {
    ChaoxiTab.Home -> tr("总览", "Home", "概要")
    ChaoxiTab.Transactions -> tr("流水", "Activity", "履歴")
    ChaoxiTab.AskAi -> tr("问 AI", "Ask AI", "AIに聞く")
    ChaoxiTab.Plan -> tr("计划", "Plan", "計画")
    ChaoxiTab.Insights -> tr("洞察", "Insights", "分析")
}

enum class ListItemPosition {
    Top, Middle, Bottom, Single;

    companion object {
        fun from(index: Int, size: Int): ListItemPosition = when {
            size <= 1 -> Single
            index == 0 -> Top
            index == size - 1 -> Bottom
            else -> Middle
        }
    }
}

@Composable
fun ListItemPosition.toShape(): CornerBasedShape {
    val outer = MaterialTheme.shapes.large
    val inner = MaterialTheme.shapes.small
    return when (this) {
        ListItemPosition.Top -> outer.copy(bottomStart = inner.bottomStart, bottomEnd = inner.bottomEnd)
        ListItemPosition.Middle -> inner
        ListItemPosition.Bottom -> outer.copy(topStart = inner.topStart, topEnd = inner.topEnd)
        ListItemPosition.Single -> outer
    }
}

@Composable
fun ChaoxiCard(
    modifier: Modifier = Modifier,
    shape: CornerBasedShape = MaterialTheme.shapes.large,
    containerColor: Color? = null,
    colors: CardColors = CardDefaults.cardColors(
        containerColor = containerColor ?: MaterialTheme.colorScheme.surfaceContainerLow
    ),
    border: BorderStroke? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = isAppInDarkTheme()
    val effectiveBorder = border ?: BorderStroke(
        width = 0.6.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.22f else 0.45f),
    )

    when {
        onLongClick != null -> {
            Card(
                modifier = modifier
                    .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                    .combinedClickable(
                        onClick = onClick ?: {},
                        onLongClick = onLongClick,
                    ),
                colors = colors,
                shape = shape,
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                border = effectiveBorder,
            ) {
                Column(modifier = Modifier.padding(contentPadding), content = content)
            }
        }
        onClick != null -> {
            Card(
                modifier = modifier.animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                onClick = onClick,
                colors = colors,
                shape = shape,
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                border = effectiveBorder,
            ) {
                Column(modifier = Modifier.padding(contentPadding), content = content)
            }
        }
        else -> {
            Card(
                modifier = modifier.animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                colors = colors,
                shape = shape,
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                border = effectiveBorder,
            ) {
                Column(modifier = Modifier.padding(contentPadding), content = content)
            }
        }
    }
}

@Composable
fun GroupedList(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

@Composable
fun GroupedRow(
    position: ListItemPosition,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val shape = position.toShape()
    val isDark = isAppInDarkTheme()
    val border = BorderStroke(
        width = 0.6.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.16f else 0.4f),
    )
    val clickModifier = when {
        onLongClick != null -> Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick)
        onClick != null -> Modifier.clickable(onClick = onClick)
        else -> Modifier
    }
    Surface(
        modifier = modifier.fillMaxWidth().clip(shape).then(clickModifier),
        color = containerColor,
        shape = shape,
        border = border,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun ChaoxiFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = isAppInDarkTheme()
    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.22f else 0.45f),
        ),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.SemiBold,
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun WavyMeter(
    fraction: Float,
    color: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
    dense: Boolean = false,
) {
    val masked = LocalMaskAmounts.current
    if (masked) return
    val target = fraction.coerceIn(0f, 1f)
    val anim = remember { Animatable(0f) }
    LaunchedEffect(target) {
        anim.animateTo(target, animationSpec = tween(durationMillis = 480))
    }
    val infinite = rememberInfiniteTransition(label = "wavyPhase")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "waveDrift",
    )
    val meterHeight = if (dense) 11.dp else 16.dp
    Canvas(modifier = modifier.fillMaxWidth().height(meterHeight)) {
        val strokePx = if (dense) 2.8.dp.toPx() else 3.8.dp.toPx()
        val cy = size.height / 2f
        val progressEnd = (size.width * anim.value).coerceIn(0f, size.width)
        val amp = if (dense) 2.1.dp.toPx() else 3.4.dp.toPx()
        val wavelength = if (dense) 15.dp.toPx() else 22.dp.toPx()

        // Remaining flat track
        if (progressEnd < size.width) {
            drawLine(
                color = trackColor,
                start = Offset(progressEnd, cy),
                end = Offset(size.width, cy),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
        }
        // Always wavy filled segment whenever progress > 0
        if (progressEnd > 1f) {
            val path = Path()
            val step = 2.5f
            var x = 0f
            path.moveTo(0f, cy + amp * sin(phase.toDouble()).toFloat())
            while (x < progressEnd) {
                x = (x + step).coerceAtMost(progressEnd)
                val y = cy + amp * sin(((2.0 * PI * x) / wavelength) + phase).toFloat()
                path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
fun GreetingHeader(
    userName: String,
    pendingCount: Int,
    onSyncClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSyncing: Boolean = false,
    aiStatusText: String? = null,
    onAiPillClick: (() -> Unit)? = null,
) {
    val hour = remember { LocalTime.now().hour }
    val (greeting, tideEmoji, tideDesc) = when (hour) {
        in 5..8 -> Triple(tr("早安", "Good Morning", "おはようございます"), "🌅", tr("晨潮轻涌", "Fresh Dawn", "清々しい朝"))
        in 9..11 -> Triple(tr("上午好", "Morning", "おはようございます"), "☀️", tr("晴朗有度", "Steady Pace", "順調な一日"))
        in 12..13 -> Triple(tr("午安", "Good Afternoon", "こんにちは"), "🍵", tr("午间小憩", "Midday Pause", "ひと休み"))
        in 14..17 -> Triple(tr("下午好", "Afternoon", "こんにちは"), "🌤️", tr("稳步前行", "On Track", "着実に前進"))
        in 18..22 -> Triple(tr("晚上好", "Good Evening", "こんばんは"), "🌙", tr("暮色复盘", "Evening Review", "夜の振り返り"))
        else -> Triple(tr("夜深了", "Late Night", "おやすみなさい"), "✨", tr("静谧记账", "Quiet Ledger", "静かな記録"))
    }
    val isDark = isAppInDarkTheme()
    val inf = rememberInfiniteTransition(label = "headerPulse")
    val breath by inf.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val syncAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing)),
        label = "syncSpin",
    )

    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Luminous avatar monogram crest
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f),
                            )
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tideEmoji,
                    fontSize = 18.sp,
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "$greeting · $tideDesc",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = userName.ifBlank { "知账" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Surface(
                modifier = Modifier.clip(CircleShape).clickable(onClick = onSyncClick),
                shape = CircleShape,
                color = if (pendingCount > 0 || isSyncing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.22f else 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = if (pendingCount > 0) 11.dp else 9.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Default.Sync,
                        contentDescription = "同步自动记账",
                        modifier = Modifier
                            .size(18.dp)
                            .then(if (isSyncing) Modifier.rotate(syncAngle) else Modifier),
                        tint = if (pendingCount > 0 || isSyncing) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                    )
                    if (pendingCount > 0) {
                        Text(
                            text = "$pendingCount",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Surface(
                modifier = Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onSettingsClick),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.22f else 0.45f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = "设置与账本管理",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!aiStatusText.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .clip(CircleShape)
                    .then(if (onAiPillClick != null) Modifier.clickable(onClick = onAiPillClick) else Modifier),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    width = 0.6.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .scale(0.85f + 0.35f * breath)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = breath)),
                    )
                    Text(
                        text = aiStatusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun CleanTransactionRow(
    entry: LedgerEntry,
    masked: Boolean,
    onClick: () -> Unit,
    showDate: Boolean = false,
) {
    val cat = AppCategories.byId(entry.categoryId)
    val catColor = Color(cat.colorHex)
    val currency = Currencies.of(entry.currency)
    val signedAmount = when (entry.type) {
        EntryType.expense -> -entry.amount
        EntryType.income -> entry.amount
        EntryType.transfer -> entry.amount
    }
    val amountColor = when (entry.type) {
        EntryType.expense -> MaterialTheme.colorScheme.expenseColor
        EntryType.income -> MaterialTheme.colorScheme.incomeColor
        EntryType.transfer -> MaterialTheme.colorScheme.transferColor
    }
    val timeText = entry.occurredLocalDateTime().format(
        DateTimeFormatter.ofPattern(if (showDate) "MM/dd HH:mm" else "HH:mm")
    )
    val channelText = entry.fundingAccount.ifBlank { entry.sourceLabel.ifBlank { entry.channel.label } }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(catColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = cat.emoji, fontSize = 19.sp)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = entry.title.ifBlank { entry.merchant.ifBlank { cat.name } },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                ) {
                    Text(
                        text = cat.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Text(
                    text = "$channelText · $timeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.needsReview) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.errorContainer) {
                        Text(
                            text = "待确认",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                } else if (entry.type == EntryType.expense && entry.refundedAmount > 0.0) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            text = if (entry.isFullyRefunded) {
                                tr("已全退", "Refunded", "全額返金")
                            } else {
                                tr(
                                    "已退 ${currency.format(entry.refundedAmount, masked = masked)}",
                                    "Refund ${currency.format(entry.refundedAmount, masked = masked)}",
                                    "返金 ${currency.format(entry.refundedAmount, masked = masked)}",
                                )
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                } else if (entry.isLinkedRefund) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Text(
                            text = tr("已冲抵原单", "Offset", "相殺済"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = currency.format(signedAmount, signed = entry.type != EntryType.transfer, masked = masked),
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = amountColor,
                fontWeight = FontWeight.Bold,
            )
            if (entry.type == EntryType.expense && entry.refundedAmount > 0.0) {
                Text(
                    text = tr(
                        "实支 ${currency.format(entry.netAmount, masked = masked)}",
                        "Net ${currency.format(entry.netAmount, masked = masked)}",
                        "実質 ${currency.format(entry.netAmount, masked = masked)}",
                    ),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun FloatingNavDock(
    selectedTab: ChaoxiTab,
    onSelectTab: (ChaoxiTab) -> Unit,
    onQuickAdd: () -> Unit,
    onVoiceOrSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dockActionIcon = when (selectedTab) {
        ChaoxiTab.AskAi -> Icons.Default.Sync
        else -> Icons.Default.Add
    }
    val dockActionDesc = when (selectedTab) {
        ChaoxiTab.AskAi -> "同步账单"
        else -> "记一笔"
    }
    val dockActionClick = when (selectedTab) {
        ChaoxiTab.AskAi -> onVoiceOrSync
        else -> onQuickAdd
    }
    val isDark = isAppInDarkTheme()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(60.dp)
                .shadow(8.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.08f)),
            shape = CircleShape,
            color = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest,
            tonalElevation = 2.dp,
            border = BorderStroke(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.28f else 0.55f),
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChaoxiTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .clickable { onSelectTab(tab) },
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.13f) else Color.Transparent,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val tabLabel = tab.localizedLabel()
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tabLabel,
                                modifier = Modifier.size(19.dp),
                                tint = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = tabLabel,
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Docked expressive squircle action button (PennyWise NavDock pattern)
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val corner by animateDpAsState(
            targetValue = if (pressed) 14.dp else 21.dp,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            label = "dockCorner",
        )
        Surface(
            modifier = Modifier
                .size(58.dp)
                .shadow(8.dp, RoundedCornerShape(corner), ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                .clip(RoundedCornerShape(corner))
                .clickable(interactionSource = interaction, indication = null, onClick = dockActionClick),
            shape = RoundedCornerShape(corner),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            Box(contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = dockActionIcon,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "dockIcon",
                ) { icon ->
                    Icon(
                        imageVector = icon,
                        contentDescription = dockActionDesc,
                        modifier = Modifier.size(25.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun TransactionRowItem(
    entry: LedgerEntry,
    position: ListItemPosition,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    showDate: Boolean = false,
) {
    val masked = LocalMaskAmounts.current
    val cat = AppCategories.byId(entry.categoryId)
    val catColor = Color(cat.colorHex)
    val currency = Currencies.of(entry.currency)
    val signedAmount = when (entry.type) {
        EntryType.expense -> -entry.amount
        EntryType.income -> entry.amount
        EntryType.transfer -> entry.amount
    }
    val amountColor = when (entry.type) {
        EntryType.expense -> MaterialTheme.colorScheme.expenseColor
        EntryType.income -> MaterialTheme.colorScheme.incomeColor
        EntryType.transfer -> MaterialTheme.colorScheme.transferColor
    }
    val dt = entry.occurredLocalDateTime()
    val timeText = dt.format(
        DateTimeFormatter.ofPattern(if (showDate) "MM/dd HH:mm" else "HH:mm")
    )
    val subtitle = buildList {
        add(cat.localizedName())
        if (entry.fundingAccount.isNotBlank()) add(entry.fundingAccount)
        else if (entry.sourceLabel.isNotBlank()) add(entry.sourceLabel)
        add(timeText)
        if (entry.needsReview) add(tr("待确认", "Review", "要確認"))
        else if (entry.type == EntryType.expense && entry.refundedAmount > 0.0) {
            add(
                if (entry.isFullyRefunded) tr("已全额退款", "Fully refunded", "全額返金")
                else tr("实支 ${currency.format(entry.netAmount, masked = masked)}", "Net ${currency.format(entry.netAmount, masked = masked)}", "実質 ${currency.format(entry.netAmount, masked = masked)}")
            )
        } else if (entry.isLinkedRefund) add(tr("已冲抵原单", "Offset", "相殺済"))
        else if (entry.isAiTagged) add(tr("AI整理", "AI", "AI整理"))
    }.joinToString(" · ")

    GroupedRow(
        position = position,
        onClick = onClick,
        onLongClick = onLongClick,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(catColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = cat.emoji, fontSize = 19.sp)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.title.ifBlank { entry.merchant.ifBlank { cat.localizedName() } },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.needsReview) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = currency.format(signedAmount, signed = entry.type != EntryType.transfer, masked = masked),
            style = MaterialTheme.typography.titleMedium.tabular(),
            color = amountColor,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun ShakeToHideEffect(
    enabled: Boolean,
    onShake: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose {}
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@DisposableEffect onDispose {}

        var lastTrigger = 0L
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0] / SensorManager.GRAVITY_EARTH
                val y = event.values[1] / SensorManager.GRAVITY_EARTH
                val z = event.values[2] / SensorManager.GRAVITY_EARTH
                val gForce = sqrt((x * x + y * y + z * z).toDouble())
                val now = System.currentTimeMillis()
                if (gForce > 2.35 && now - lastTrigger > 1200L) {
                    lastTrigger = now
                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onShake()
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomCategoryCreatorDialog(
    initial: CustomCategory? = null,
    defaultType: EntryType = EntryType.expense,
    onDismiss: () -> Unit,
    onSave: (CustomCategory) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var type by remember(initial, defaultType) {
        mutableStateOf(initial?.type ?: if (defaultType == EntryType.income) EntryType.income else EntryType.expense)
    }
    var emoji by remember(initial) { mutableStateOf(initial?.emoji ?: "🏷️") }
    var colorHex by remember(initial) { mutableLongStateOf(initial?.colorHex ?: 0xFF00897B) }

    val emojiChoices = remember {
        listOf("🏷️", "🧋", "🎮", "💄", "🎁", "🧾", "🪴", "🐶", "☕", "🎨", "💊", "🏋️", "📦", "🪙", "💎", "🎵")
    }
    val colorChoices = remember {
        listOf(0xFF00897B, 0xFFE67E22, 0xFFD81B60, 0xFF5C6BC0, 0xFF1E88E5, 0xFF2E7D32, 0xFF8E24AA, 0xFF00ACC1)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("新建自定义分类", "New Custom Category", "カスタムカテゴリ作成") else tr("编辑自定义分类", "Edit Custom Category", "カテゴリ編集")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(EntryType.expense, EntryType.income).forEach { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(t.localizedLabel()) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 12) name = it },
                    label = { Text(tr("分类名称（如：奶茶、摄影）", "Category name (e.g., Coffee)", "カテゴリ名（例：カフェ、趣味）")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = emoji,
                    onValueChange = { if (it.length <= 4) emoji = it },
                    label = { Text(tr("图标 Emoji", "Icon Emoji", "アイコン Emoji")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    emojiChoices.forEach { e ->
                        val selected = emoji == e
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.clip(CircleShape).clickable { emoji = e },
                        ) {
                            Text(e, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    colorChoices.forEach { hex ->
                        val selected = colorHex == hex
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .then(
                                    if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    else Modifier
                                )
                                .clickable { colorHex = hex },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val saved = CustomCategory(
                        id = initial?.id ?: ("custom_" + UUID.randomUUID().toString().take(8)),
                        name = name.trim(),
                        type = type,
                        emoji = emoji.trim().ifBlank { "🏷️" },
                        colorHex = colorHex,
                    )
                    onSave(saved)
                },
                enabled = name.trim().isNotEmpty(),
            ) {
                Text(tr("保存分类", "Save", "保存"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel", "キャンセル")) }
        },
    )
}

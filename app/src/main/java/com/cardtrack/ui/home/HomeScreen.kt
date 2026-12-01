package com.cardtrack.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cardtrack.Permissions
import com.cardtrack.data.CardEntity
import com.cardtrack.data.TransactionEntity
import com.cardtrack.data.displayName
import com.cardtrack.domain.Alerts
import com.cardtrack.domain.Money
import com.cardtrack.domain.PeriodType
import com.cardtrack.ui.components.BarChart
import com.cardtrack.ui.components.CategoryBadge
import com.cardtrack.ui.components.DonutChart
import com.cardtrack.ui.components.EmptyState
import com.cardtrack.ui.components.IconBadge
import com.cardtrack.domain.Category
import com.cardtrack.ui.transactions.ActivityRequest
import com.cardtrack.ui.components.Refreshable
import com.cardtrack.ui.components.SourceFilter
import com.cardtrack.ui.components.PeriodNavigator
import com.cardtrack.ui.components.ProgressTrack
import com.cardtrack.ui.components.SectionCard
import com.cardtrack.ui.components.SegmentedControl
import com.cardtrack.ui.components.TransactionRow
import com.cardtrack.ui.theme.AppColors
import com.cardtrack.ui.theme.cardBrush
import com.cardtrack.ui.theme.color
import com.cardtrack.ui.theme.heroBrush
import com.cardtrack.ui.theme.levelColor
import com.cardtrack.ui.transactions.TransactionSheet
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenSettings: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenActivity: (ActivityRequest) -> Unit,
    onOpenCards: () -> Unit,
    onOpenLimits: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val importStatus by vm.importStatus.collectAsStateWithLifecycle()
    val unread by vm.unread.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var hasSms by remember { mutableStateOf(Permissions.hasSms(context)) }
    LifecycleResumeEffect(Unit) {
        hasSms = Permissions.hasSms(context)
        vm.onResume()
        onPauseOrDispose { }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasSms = Permissions.hasSms(context)
        if (hasSms) vm.importInbox(6)
    }

    var editing by remember { mutableStateOf<TransactionEntity?>(null) }
    val cardsById = remember(state.cards) { state.cards.associateBy { it.id } }
    // Activity with the same filters as the dashboard, optionally narrowed to one category.
    val f = state.filter
    val openActivity = { category: Category? ->
        onOpenActivity(ActivityRequest(period = f.period, cardId = f.cardId, method = f.method, category = category))
    }

    Refreshable {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Header(unread, onOpenInbox, onOpenSettings) }

        item {
            SegmentedControl(
                options = PeriodType.entries,
                selected = state.filter.period.type,
                label = { it.label },
                onSelect = vm::setPeriodType,
            )
        }

        item {
            PeriodNavigator(
                period = state.filter.period,
                onPrevious = vm::previousPeriod,
                onNext = vm::nextPeriod,
                onToday = vm::jumpToToday,
            ) {
                SourceFilter(state.cards, state.filter.cardId, state.filter.method, vm::setSource)
            }
        }

        if (!hasSms) {
            item { PermissionBanner { permissionLauncher.launch(Permissions.all) } }
        } else if (!settings.importDone && importStatus == ImportStatus.Idle) {
            item {
                InfoBanner(
                    title = "Import your past card spends?",
                    message = "Scan the last 6 months of bank SMS once to build your history.",
                    action = "Import",
                    onAction = { vm.importInbox(6) },
                )
            }
        }
        when (val s = importStatus) {
            is ImportStatus.Running -> item {
                ImportProgress(if (s.recheck) "Re-checking your messages with improved rules…" else "Reading your card messages…")
            }
            is ImportStatus.Done -> item {
                val r = s.result
                InfoBanner(
                    title = when {
                        r.error != null -> r.error
                        r.previous != null -> "Re-checked your messages"
                        else -> "Found ${r.added} card transactions"
                    },
                    message = when {
                        r.error != null -> "Allow SMS access and try again."
                        r.previous != null && r.previous > r.added ->
                            "Removed ${r.previous - r.added} messages that weren't card spends (OTPs, bill reminders, " +
                                "autopay setup, duplicates). Tap any spend to see the SMS it came from."
                        r.previous != null -> "Everything still matches. Tap any spend to see the SMS it came from."
                        else -> "Scanned ${r.scanned} messages. Tap any spend to see the SMS it came from."
                    },
                    action = null,
                    onAction = {},
                    onClose = vm::dismissImport,
                )
            }
            ImportStatus.Idle -> Unit
        }

        if (state.loading) return@LazyColumn

        if (!state.hasAnyData) {
            item {
                SectionCard {
                    EmptyState(
                        title = "No card spends yet",
                        message = "When your bank sends a credit card SMS, it shows up here automatically. " +
                            "You can also add a card or a spend manually.",
                    )
                }
            }
            return@LazyColumn
        }

        item {
            HeroCard(
                state,
                settings.alertLevels,
                onOpenLimits,
                onPrevious = vm::previousPeriod,
                onOpen = { openActivity(null) },
                onShowAll = vm::setIncludeNotCounted,
            )
        }
        if (!state.periodEmpty) item { StatsRow(state, onOpen = { editing = it }) }

        if (state.cardSummaries.isNotEmpty()) {
            item {
                Column {
                    SectionTitle(
                        if (state.cardSummaries.any { it.card.isAccount }) "Cards & accounts" else "Your cards",
                        "Manage",
                        onOpenCards,
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(state.cardSummaries, key = { it.card.id }) { CardTile(it, onOpenCards) }
                    }
                }
            }
        }

        if (!state.periodEmpty) {
            item { TrendCard(state) }
            item { CategoryCard(state, onOpen = { openActivity(it) }) }
            if (state.merchants.isNotEmpty()) item { MerchantsCard(state) }
        }

        item {
            // When the selected period is empty, show the latest spends (with dates) instead of an empty list.
            val showLatest = state.periodEmpty && state.latest.isNotEmpty()
            SectionCard(
                title = if (showLatest) "Your latest spends" else "Recent",
                action = { TextButton(onClick = { openActivity(null) }) { Text("See all") } },
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
            ) {
                val list = if (showLatest) state.latest else state.recent
                if (list.isEmpty()) {
                    Text(
                        "Nothing in this period.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                list.forEach { t ->
                    TransactionRow(
                        t,
                        t.cardId?.let(cardsById::get),
                        onClick = { editing = t },
                        showTime = !showLatest,
                        showDate = showLatest,
                    )
                }
            }
        }
    }
    }

    editing?.let { t ->
        TransactionSheet(
            initial = t,
            cards = state.cards,
            onDismiss = { editing = null },
            onSave = { updated, applyAll -> vm.save(updated, applyAll); editing = null },
            onDelete = { vm.delete(it); editing = null },
        )
    }
}

@Composable
private fun Header(unread: Int, onOpenInbox: () -> Unit, onOpenSettings: () -> Unit) {
    val greeting = when (LocalTime.now().hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(greeting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Your spending", style = MaterialTheme.typography.headlineMedium)
        }
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
            IconButton(onClick = onOpenInbox) {
                BadgedBox(
                    badge = {
                        if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) }
                    },
                ) {
                    Icon(
                        if (unread > 0) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone,
                        contentDescription = if (unread > 0) "Notifications, $unread new" else "Notifications",
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
            IconButton(onClick = onOpenSettings) { Icon(Icons.Rounded.Settings, contentDescription = "Settings") }
        }
    }
}

/** At most this many lines; the rest are summed into one "N more" line. */
private const val NOT_COUNTED_LINES = 4

/**
 * Money left out of the Spent total, in red: card bill payments, then each "Don't count" spend by the note the
 * user gave it (e.g. "Rent  −₹14,500"), and the sum of them all.
 */
@Composable
private fun NotCountedLines(state: HomeState) {
    val lines = buildList {
        if (state.billPayments > 0) add("Card bill payments" to state.billPayments)
        state.notCounted.forEach { add((if (it.count > 1) "${it.label} ×${it.count}" else it.label) to it.amount) }
    }
    val shown = if (lines.size > NOT_COUNTED_LINES) lines.take(NOT_COUNTED_LINES - 1) else lines
    val rest = lines.drop(shown.size)
    Column(Modifier.fillMaxWidth()) {
        Text(
            "Not counted in spending",
            style = MaterialTheme.typography.labelSmall,
            color = AppColors.OnHeroBill.copy(alpha = 0.8f),
        )
        Spacer(Modifier.height(4.dp))
        shown.forEach { (label, amount) -> NotCountedRow(label, amount) }
        if (rest.isNotEmpty()) NotCountedRow("${rest.size} more", rest.sumOf { it.second })
        if (lines.size > 1) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(AppColors.OnHeroBill.copy(alpha = 0.3f)))
            Spacer(Modifier.height(4.dp))
            NotCountedRow("Total not counted", state.notCountedTotal, bold = true)
        }
    }
}

/** "Show all spending": on, the total includes "Don't count" spends; off, they're listed in red instead. */
@Composable
private fun ShowAllSwitch(on: Boolean, amount: Long, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable { onChange(!on) }
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Show all spending", style = MaterialTheme.typography.labelLarge, color = Color.White)
            Text(
                (if (on) "Includes " else "Adds ") + "${Money.format(amount)} marked Don't count",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
        Switch(
            checked = on,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF312E81),
                checkedTrackColor = Color.White,
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White.copy(alpha = 0.75f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.12f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.4f),
            ),
        )
    }
}

@Composable
private fun NotCountedRow(label: String, amount: Long, bold: Boolean = false) {
    val style = MaterialTheme.typography.labelMedium.let { if (bold) it.copy(fontWeight = FontWeight.SemiBold) else it }
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = style,
            color = AppColors.OnHeroBill,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text("−" + Money.format(amount), style = style, color = AppColors.OnHeroBill)
    }
}

@Composable
private fun HeroCard(
    state: HomeState,
    alertLevels: List<Long>,
    onOpenLimits: () -> Unit,
    onPrevious: () -> Unit,
    onOpen: () -> Unit,
    onShowAll: (Boolean) -> Unit,
) {
    val period = state.filter.period
    val rupees by animateIntAsState((state.total / 100).toInt(), label = "total")
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(heroBrush)
            // Tap to see these transactions in Activity, with the same period and filter.
            .clickable(onClick = onOpen),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Color.White.copy(alpha = 0.06f), radius = size.width * 0.42f, center = Offset(size.width * 0.98f, 0f))
            drawCircle(Color.White.copy(alpha = 0.04f), radius = size.width * 0.3f, center = Offset(size.width * 0.82f, size.height))
        }
        Column(Modifier.padding(22.dp)) {
            Text(
                "Spent · ${period.title()}" + (period.dateRange()?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.72f),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                Money.format(rupees * 100L),
                style = MaterialTheme.typography.displaySmall,
                color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            if (state.periodEmpty) {
                // A bare "₹0" looks broken; say why and offer the previous period.
                Text(
                    "No spends ${period.nounPhrase()}" + if (period.contains(LocalDate.now())) " yet" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.85f),
                )
                if (state.previousTotal > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${period.previousLabel()}: ${Money.format(state.previousTotal)}  →",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onPrevious)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            } else {
                ChangePill(state.total, state.previousTotal, period.comparisonLabel())
            }

            // Card bill payments and "Don't count" spends are left out; listed so the total isn't a mystery.
            if (state.notCountedTotal > 0) {
                Spacer(Modifier.height(12.dp))
                NotCountedLines(state)
            }
            // Only offered when there's something to add.
            if (state.notCountedSpends > 0) {
                Spacer(Modifier.height(10.dp))
                ShowAllSwitch(state.filter.includeNotCounted, state.notCountedSpends, onShowAll)
            }

            Spacer(Modifier.height(18.dp))
            val b = state.budget
            if (b != null) {
                val heading = if (period.type == PeriodType.MONTH) "Monthly limit" else "${b.label} limit"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(heading, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f))
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${(b.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = levelColor(b.fraction, onDark = true),
                    )
                }
                Spacer(Modifier.height(8.dp))
                ProgressTrack(
                    b.fraction,
                    color = levelColor(b.fraction, onDark = true),
                    trackColor = Color.White.copy(alpha = 0.15f),
                    height = 10.dp,
                )
                Spacer(Modifier.height(8.dp))
                val line = when {
                    b.remaining < 0 -> "${Money.format(-b.remaining)} over your ${Money.format(b.limit)} limit"
                    b.perDay != null ->
                        "${Money.format(b.remaining)} left of ${Money.format(b.limit)} · ${Money.format(b.perDay!!)}/day for ${Money.days(b.daysLeft ?: 1)}"
                    else -> "${Money.format(b.spent)} of ${Money.format(b.limit)}"
                }
                Text(line, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
            } else if (state.filter.method == null && state.filter.cardId == null) {
                Text(
                    "Set a monthly spending limit  →",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onOpenLimits)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }

            // Spending alert levels apply to this month across all cards.
            val levels = Alerts.normalizeLevels(alertLevels)
            if (levels.isNotEmpty() && period.type == PeriodType.MONTH && period.contains(LocalDate.now()) &&
                state.filter.cardId == null
            ) {
                val next = levels.firstOrNull { it > state.total }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpenLimits),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (next != null) "Next alert at ${Money.format(next)} · ${Money.format(next - state.total)} to go"
                        else "All ${levels.size} spending alerts passed this month",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChangePill(current: Long, previous: Long, label: String) {
    val text: String
    val up: Boolean
    if (previous <= 0L) return // nothing to compare with yet
    val pct = ((current - previous) * 100 / previous)
    up = pct >= 0
    text = "${abs(pct)}% $label"
    val tint = if (up) AppColors.OnHeroWarn else AppColors.OnHeroGood
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (up) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.9f))
    }
}

@Composable
private fun StatsRow(state: HomeState, onOpen: (TransactionEntity) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatTile("Spends", state.count.toString(), Modifier.weight(1f))
        if (state.filter.period.type == PeriodType.DAY) {
            StatTile("Refunds", Money.short(state.refunds), Modifier.weight(1f))
        } else {
            StatTile("Daily average", Money.short(state.dailyAverage), Modifier.weight(1f))
        }
        val biggest = state.biggest
        StatTile(
            "Biggest",
            biggest?.let { Money.short(it.amount) } ?: "—",
            Modifier.weight(1f),
            footnote = biggest?.merchant,
            onClick = biggest?.let { b -> { onOpen(b) } },
        )
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier.clip(shape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            Text(
                footnote ?: " ",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, action: String, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun CardTile(s: CardSummary, onClick: () -> Unit) {
    val white = Color.White
    Box(
        Modifier
            .width(268.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(cardBrush(s.card))
            .clickable(onClick = onClick)
            .padding(18.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.card.nickname?.takeIf { it.isNotBlank() } ?: s.card.bank,
                    style = MaterialTheme.typography.titleSmall,
                    color = white,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    (if (s.card.isAccount) "A/c " else "") + "•••• ${s.card.last4}",
                    style = MaterialTheme.typography.labelLarge,
                    color = white.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (s.card.isAccount) "Paid this month" else "Available limit",
                style = MaterialTheme.typography.labelMedium,
                color = white.copy(alpha = 0.7f),
            )
            Text(
                if (s.card.isAccount) Money.format(s.monthSpend) else s.available?.let { Money.format(it) } ?: "—",
                style = MaterialTheme.typography.headlineSmall,
                color = white,
            )
            Spacer(Modifier.height(10.dp))
            val util = s.utilization
            if (s.card.isAccount) {
                Text("UPI & bank payments", style = MaterialTheme.typography.labelSmall, color = white.copy(alpha = 0.7f))
            } else if (util != null) {
                ProgressTrack(util, color = levelColor(util / 0.9f, onDark = true), trackColor = white.copy(alpha = 0.2f), height = 6.dp)
                Spacer(Modifier.height(6.dp))
                Text(
                    "${(util * 100).toInt()}% used of ${Money.format(s.card.creditLimit ?: 0L)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = white.copy(alpha = 0.8f),
                )
            } else {
                Text(
                    "Add your credit limit to see usage",
                    style = MaterialTheme.typography.labelSmall,
                    color = white.copy(alpha = 0.7f),
                )
            }
            Spacer(Modifier.height(12.dp))
            if (!s.card.isAccount) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "This cycle ${Money.format(s.cycleSpend)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = white,
                    modifier = Modifier.weight(1f),
                )
                DuePill(s)
            }
        }
    }
}

@Composable
fun DuePill(s: CardSummary, onDark: Boolean = true) {
    val days = s.daysToDue ?: return
    val (text, urgent) = when {
        s.isPaid -> "Paid ✓" to false
        days == 0L -> "Due today" to true
        days == 1L -> "Due tomorrow" to true
        else -> "Due in ${days}d" to (days <= 3)
    }
    val bg = when {
        urgent -> AppColors.Danger.copy(alpha = if (onDark) 0.85f else 0.15f)
        onDark -> Color.White.copy(alpha = 0.16f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when {
        onDark -> Color.White
        urgent -> AppColors.Danger
        else -> MaterialTheme.colorScheme.onSurface
    }
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun TrendCard(state: HomeState) {
    val period = state.filter.period
    var selected by remember(period, state.filter.cardId) { mutableStateOf<Int?>(null) }
    val idx = selected?.takeIf { it in state.buckets.indices }
    val peak = state.buckets.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }
    val subtitle = when {
        idx != null -> "${period.bucketTitle(idx)} · ${Money.format(state.buckets[idx])}"
        peak != null -> "Highest: ${period.bucketTitle(peak.index)} · ${Money.format(peak.value)}"
        else -> "No spending in this period"
    }
    SectionCard(title = "Spending trend", subtitle = subtitle) {
        BarChart(
            values = state.buckets,
            selectedIndex = idx,
            onSelect = { selected = it },
            axisLabel = period::axisLabel,
        )
    }
}

@Composable
private fun CategoryCard(state: HomeState, onOpen: (Category) -> Unit) {
    SectionCard(title = "Where your money went") {
        if (state.categories.isEmpty()) {
            Text("No spending in this period.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            DonutChart(
                slices = state.categories.map { it.category.color to it.amount.toFloat() },
                modifier = Modifier.size(176.dp),
                thickness = 20.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Money.short(state.categories.sumOf { it.amount }), style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${state.categories.size} categories",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            state.categories.forEach { c ->
                // Tap a category to see its transactions in Activity.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onOpen(c.category) },
                ) {
                    CategoryBadge(c.category, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row {
                            Text(c.category.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(Money.format(c.amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProgressTrack(c.fraction, c.category.color, Modifier.weight(1f), height = 6.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${(c.fraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(32.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MerchantsCard(state: HomeState) {
    SectionCard(title = "Top merchants") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            state.merchants.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(m.category.color.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            m.name.take(1).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            color = m.category.color,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${m.count} spend${if (m.count == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(Money.format(m.amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PermissionBanner(onAllow: () -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Sms, MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    "Track card spends automatically",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Spent Tracker reads only your bank's credit card SMS to log each spend, and alerts you near your limits.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f))
                Spacer(Modifier.width(6.dp))
                Text(
                    "No internet access. Your data never leaves this phone.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                )
            }
            Spacer(Modifier.height(14.dp))
            Button(onClick = onAllow, modifier = Modifier.fillMaxWidth()) { Text("Allow SMS & notifications") }
        }
    }
}

@Composable
private fun InfoBanner(
    title: String,
    message: String,
    action: String?,
    onAction: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
            }
            if (action != null) TextButton(onClick = onAction) { Text(action) }
            if (onClose != null) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Dismiss") }
            }
        }
    }
}

@Composable
private fun ImportProgress(text: String) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

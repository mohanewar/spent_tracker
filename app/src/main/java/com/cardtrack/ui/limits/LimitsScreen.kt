package com.cardtrack.ui.limits

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.cardtrack.domain.Alerts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.cardtrack.data.AppSettings
import com.cardtrack.data.BudgetKeys
import com.cardtrack.data.Repository
import com.cardtrack.data.displayName
import com.cardtrack.data.net
import com.cardtrack.domain.Category
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import com.cardtrack.ui.components.Refreshable
import com.cardtrack.ui.components.IconBadge
import com.cardtrack.ui.components.ProgressTrack
import com.cardtrack.ui.components.ScreenHeader
import com.cardtrack.ui.components.SectionCard
import com.cardtrack.ui.home.Insights
import com.cardtrack.ui.theme.AppColors
import com.cardtrack.ui.theme.cardSwatch
import com.cardtrack.ui.theme.color
import com.cardtrack.ui.theme.icon
import com.cardtrack.ui.theme.levelColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class LimitRow(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val tint: Color,
    val spent: Long,
    val limit: Long?,
)

data class LimitsState(
    val loading: Boolean = true,
    val overall: LimitRow? = null,
    val cards: List<LimitRow> = emptyList(),
    val categories: List<LimitRow> = emptyList(),
    val freeCategories: List<Category> = emptyList(),
    val threshold: Int = 80,
    /** Spending alert levels, lowest first. */
    val levels: List<Long> = emptyList(),
    val monthLabel: String = "",
    val daysLeft: Int = 0,
)

class LimitsViewModel(private val repo: Repository) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    private val month = YearMonth.now()
    private val from = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val to = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    val state: StateFlow<LimitsState> = combine(
        repo.budgets,
        repo.cards,
        repo.transactionsBetween(from, to),
        repo.settings.settings,
    ) { budgets, cards, tx, settings: AppSettings ->
        val visible = Insights.visibleTo(cards)
        val monthTx = tx.filter(visible)
        val limitOf = budgets.associate { it.id to it.amount }
        val today = LocalDate.now()

        val overall = LimitRow(
            id = BudgetKeys.OVERALL,
            title = "All cards",
            icon = Icons.Rounded.Savings,
            tint = AppColors.HeroEnd,
            spent = monthTx.sumOf { it.net() },
            limit = limitOf[BudgetKeys.OVERALL],
        )
        val cardRows = cards.filter { !it.hidden }.map { c ->
            LimitRow(
                id = BudgetKeys.card(c.id),
                title = c.displayName(),
                icon = Icons.Rounded.CreditCard,
                tint = cardSwatch(c),
                spent = monthTx.filter { it.cardId == c.id }.sumOf { it.net() },
                limit = limitOf[BudgetKeys.card(c.id)],
            )
        }
        val catRows = Category.entries
            .filter { limitOf.containsKey(BudgetKeys.category(it)) }
            .map { c ->
                LimitRow(
                    id = BudgetKeys.category(c),
                    title = c.label,
                    icon = c.icon,
                    tint = c.color,
                    spent = monthTx.filter { it.category == c }.sumOf { it.net() },
                    limit = limitOf[BudgetKeys.category(c)],
                )
            }
        LimitsState(
            loading = false,
            overall = overall,
            cards = cardRows,
            categories = catRows,
            freeCategories = Category.entries.filter { !limitOf.containsKey(BudgetKeys.category(it)) },
            threshold = settings.alertThreshold,
            levels = Alerts.normalizeLevels(settings.alertLevels),
            monthLabel = today.format(Fmt.monthName),
            daysLeft = today.lengthOfMonth() - today.dayOfMonth + 1,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LimitsState())

    fun setLimit(id: String, amount: Long?) = viewModelScope.launch { repo.setBudget(id, amount) }

    fun setLevels(levels: List<Long>) = viewModelScope.launch { repo.setAlertLevels(levels) }
}

@Composable
fun LimitsScreen(vm: LimitsViewModel, onOpenSettings: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<LimitRow?>(null) }
    var addingCategory by remember { mutableStateOf(false) }
    // Index of the alert level being edited; -1 = adding a new one; null = closed.
    var editingLevel by remember { mutableStateOf<Int?>(null) }
    if (state.loading) return

    Refreshable {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader("Spending limits", subtitle = "${state.monthLabel} · resets on the 1st")
        }

        state.overall?.let { o ->
            item { OverallCard(o, state.daysLeft, onEdit = { editing = o }) }
            item {
                LevelsCard(
                    spent = o.spent,
                    levels = state.levels,
                    monthLabel = state.monthLabel,
                    onEdit = { editingLevel = it },
                    onAdd = { editingLevel = -1 },
                    onPreset = { vm.setLevels(listOf(20_000_00L, 30_000_00L, 50_000_00L)) },
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onOpenSettings),
            ) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NotificationsActive, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "You'll be alerted at ${state.threshold}% and 100% of each limit. Tap to change.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }

        if (state.cards.isNotEmpty()) {
            item {
                SectionCard(title = "Per card", subtitle = "Monthly spending limit for each card") {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        state.cards.forEach { row -> LimitItem(row, onClick = { editing = row }) }
                    }
                }
            }
        }

        item {
            SectionCard(title = "Per category", subtitle = "e.g. keep Food under ₹5,000") {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    state.categories.forEach { row -> LimitItem(row, onClick = { editing = row }) }
                    if (state.freeCategories.isNotEmpty()) {
                        OutlinedButton(onClick = { addingCategory = true }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add category limit")
                        }
                    }
                }
            }
        }
    }
    }

    editing?.let { row ->
        AmountDialog(
            title = "${row.title} · monthly limit",
            initial = row.limit,
            onDismiss = { editing = null },
            onSave = { vm.setLimit(row.id, it); editing = null },
        )
    }
    editingLevel?.let { index ->
        val current = state.levels.getOrNull(index)
        AmountDialog(
            title = if (current == null) "New alert level" else "Alert level ${index + 1}",
            initial = current,
            onDismiss = { editingLevel = null },
            onSave = { amount ->
                val rest = state.levels.filterIndexed { i, _ -> i != index }
                vm.setLevels(if (amount == null) rest else rest + amount)
                editingLevel = null
            },
        )
    }
    if (addingCategory) {
        CategoryLimitDialog(
            options = state.freeCategories,
            onDismiss = { addingCategory = false },
            onSave = { c, amount -> vm.setLimit(BudgetKeys.category(c), amount); addingCategory = false },
        )
    }
}

@Composable
private fun OverallCard(row: LimitRow, daysLeft: Int, onEdit: () -> Unit) {
    SectionCard(title = "Monthly limit", subtitle = "Total across all cards") {
        val limit = row.limit
        if (limit == null) {
            Text(
                "Spent ${Money.format(row.spent)} so far this month. Set a limit to get warned before you overspend.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Set monthly limit") }
            return@SectionCard
        }
        val fraction = row.spent.toFloat() / limit
        val left = limit - row.spent
        Row(verticalAlignment = Alignment.Bottom) {
            Text(Money.format(row.spent), style = MaterialTheme.typography.headlineMedium)
            Text(
                "  of ${Money.format(limit)}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        ProgressTrack(fraction, levelColor(fraction), height = 12.dp)
        Spacer(Modifier.height(10.dp))
        Row {
            Text(
                if (left >= 0) "${Money.format(left)} left" else "${Money.format(-left)} over",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (left >= 0) MaterialTheme.colorScheme.onSurface else AppColors.Danger,
                modifier = Modifier.weight(1f),
            )
            if (left > 0) {
                Text(
                    "≈ ${Money.format(left / daysLeft.coerceAtLeast(1))}/day for ${Money.days(daysLeft)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onEdit, contentPadding = PaddingValues(0.dp)) { Text("Change limit") }
    }
}

/** Amber, orange, then red as the levels go up (same colours as the notifications). */
private fun levelTint(number: Int, count: Int): Color = when (count - number) {
    0 -> AppColors.Danger
    1 -> Color(0xFFF97316)
    else -> AppColors.Warning
}

@Composable
private fun LevelsCard(
    spent: Long,
    levels: List<Long>,
    monthLabel: String,
    onEdit: (Int) -> Unit,
    onAdd: () -> Unit,
    onPreset: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SectionCard(
        title = "Spending alerts",
        subtitle = "Up to ${Alerts.MAX_LEVELS} levels. You get a notification each time this month's spending passes one.",
    ) {
        if (levels.isEmpty()) {
            Text(
                "Spent ${Money.format(spent)} in $monthLabel so far. Add levels like ₹20,000, ₹30,000 and ₹50,000 " +
                    "for a heads-up, a warning and a final alert.",
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onPreset, modifier = Modifier.fillMaxWidth()) { Text("Use ₹20,000 · ₹30,000 · ₹50,000") }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Set my own amounts")
            }
            return@SectionCard
        }

        Row(verticalAlignment = Alignment.Bottom) {
            Text(Money.format(spent), style = MaterialTheme.typography.headlineSmall)
            Text(
                "  spent in $monthLabel",
                style = MaterialTheme.typography.bodyMedium,
                color = muted,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        LevelsBar(spent, levels)
        Spacer(Modifier.height(8.dp))
        levels.forEachIndexed { i, level ->
            val tint = levelTint(i + 1, levels.size)
            val passed = spent >= level
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onEdit(i) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = tint, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(Money.format(level), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(
                        if (passed) "Passed this month" else "${Money.format(level - spent)} to go",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
                if (passed) Icon(Icons.Rounded.CheckCircle, contentDescription = "Passed", tint = tint)
                else Text("Edit", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (levels.size < Alerts.MAX_LEVELS) {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add alert level")
            }
        }
        if (levels.any { spent >= it }) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Levels already passed won't alert again until next month. Tap a level to change or remove it.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
    }
}

/** This month's spending against the alert levels, with a tick at each level. */
@Composable
private fun LevelsBar(spent: Long, levels: List<Long>) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val passed = levels.count { spent >= it }
    val fill = if (passed == 0) MaterialTheme.colorScheme.primary else levelTint(passed, levels.size)
    val ticks = levels.mapIndexed { i, l -> l to levelTint(i + 1, levels.size) }
    val scale = maxOf(levels.last(), spent).toFloat() * 1.08f
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val barH = 10.dp.toPx()
        val top = (size.height - barH) / 2
        val r = CornerRadius(barH / 2)
        drawRoundRect(track, topLeft = Offset(0f, top), size = Size(size.width, barH), cornerRadius = r)
        val w = (spent.coerceAtLeast(0) / scale * size.width).coerceIn(0f, size.width)
        if (w > 0f) drawRoundRect(fill, topLeft = Offset(0f, top), size = Size(maxOf(w, barH), barH), cornerRadius = r)
        ticks.forEach { (level, color) ->
            val x = level / scale * size.width
            drawRoundRect(
                color,
                topLeft = Offset(x - 1.5.dp.toPx(), 0f),
                size = Size(3.dp.toPx(), size.height),
                cornerRadius = CornerRadius(1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun LimitItem(row: LimitRow, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(row.icon, row.tint, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge)
                val limit = row.limit
                Text(
                    if (limit == null) "Spent ${Money.format(row.spent)} · no limit"
                    else "${Money.format(row.spent)} of ${Money.format(limit)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val limit = row.limit
            if (limit == null) {
                Text("Set", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else {
                val pct = (row.spent * 100 / limit).toInt()
                Text("$pct%", style = MaterialTheme.typography.labelLarge, color = levelColor(pct / 100f))
            }
        }
        row.limit?.let { limit ->
            Spacer(Modifier.height(8.dp))
            val f = row.spent.toFloat() / limit
            ProgressTrack(f, levelColor(f), height = 6.dp)
        }
    }
}

@Composable
private fun AmountDialog(title: String, initial: Long?, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    var text by remember { mutableStateOf(initial?.let { Money.toInput(it) } ?: "") }
    val amount = Money.parseToPaise(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' } },
                label = { Text("Amount (₹)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
        confirmButton = {
            TextButton(enabled = amount != null && amount > 0, onClick = { onSave(amount) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (initial != null) {
                    TextButton(onClick = { onSave(null) }) { Text("Remove", color = AppColors.Danger) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CategoryLimitDialog(options: List<Category>, onDismiss: () -> Unit, onSave: (Category, Long) -> Unit) {
    var selected by remember { mutableStateOf(options.first()) }
    var text by remember { mutableStateOf("") }
    val amount = Money.parseToPaise(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Category limit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    options.forEach { c ->
                        FilterChip(
                            selected = selected == c,
                            onClick = { selected = c },
                            label = { Text(c.label) },
                            leadingIcon = { Icon(c.icon, null, tint = c.color, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' } },
                    label = { Text("Monthly limit (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = amount != null && amount > 0, onClick = { onSave(selected, amount ?: 0L) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

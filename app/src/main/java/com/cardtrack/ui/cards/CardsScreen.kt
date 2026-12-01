package com.cardtrack.ui.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.cardtrack.data.CARD_COLOR_COUNT
import com.cardtrack.data.CardEntity
import java.time.Instant
import com.cardtrack.data.displayName
import com.cardtrack.data.Repository
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import com.cardtrack.ui.components.Refreshable
import com.cardtrack.ui.components.EmptyState
import com.cardtrack.ui.components.ProgressTrack
import com.cardtrack.ui.components.ScreenHeader
import com.cardtrack.ui.components.SectionCard
import com.cardtrack.ui.home.CardSummary
import com.cardtrack.ui.home.DuePill
import com.cardtrack.ui.home.Insights
import com.cardtrack.ui.theme.cardBrush
import com.cardtrack.ui.theme.levelColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class CardsViewModel(private val repo: Repository) : ViewModel() {
    private val recentFrom = LocalDate.now().minusDays(62).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    val state: StateFlow<List<CardSummary>?> =
        combine(repo.cards, repo.transactionsBetween(recentFrom, Long.MAX_VALUE)) { cards, tx ->
            cards.map { Insights.cardSummary(it, tx) }
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun save(card: CardEntity) = viewModelScope.launch { repo.saveCard(card) }
}

@Composable
fun CardsScreen(vm: CardsViewModel) {
    val summaries by vm.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<CardEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    val list = summaries ?: return

    Refreshable {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader("Cards", subtitle = "Limits, cycles & bills") {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
                    IconButton(onClick = { adding = true }) { Icon(Icons.Rounded.Add, contentDescription = "Add card") }
                }
            }
        }

        val active = list.filter { !it.card.hidden }
        if (active.isEmpty()) {
            item {
                SectionCard {
                    EmptyState(
                        title = "No cards yet",
                        message = "Cards are added automatically from your bank's SMS. You can also add one with the + button.",
                    )
                }
            }
        } else {
            item { TotalsCard(active) }
        }

        items(list, key = { it.card.id }) { s ->
            CardPanel(s, onEdit = { editing = s.card })
        }
    }
    }

    editing?.let { card ->
        CardEditDialog(
            card = card,
            isNew = false,
            available = list.firstOrNull { it.card.id == card.id }?.available,
            onDismiss = { editing = null },
            onSave = { vm.save(it); editing = null },
        )
    }
    if (adding) {
        CardEditDialog(
            card = CardEntity(bank = "", last4 = "", colorIndex = list.size % CARD_COLOR_COUNT),
            isNew = true,
            onDismiss = { adding = false },
            onSave = { vm.save(it); adding = false },
        )
    }
}

@Composable
private fun TotalsCard(active: List<CardSummary>) {
    val credit = active.filter { it.card.isCredit }
    val available = credit.mapNotNull { it.card.availableLimit }.sum()
    val limits = credit.mapNotNull { it.card.creditLimit }.sum()
    val due = credit.filter { !it.isPaid }.mapNotNull { it.card.statementTotalDue }.sum()
    SectionCard {
        Row {
            Column(Modifier.weight(1f)) {
                Text("Total available", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Money.format(available), style = MaterialTheme.typography.headlineSmall)
                if (limits > 0) {
                    Text(
                        "of ${Money.format(limits)} total limit",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("Bills to pay", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Money.format(due), style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${credit.size} credit card${if (credit.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (limits > 0 && available <= limits) {
            Spacer(Modifier.height(12.dp))
            val used = (limits - available).toFloat() / limits
            ProgressTrack(used, levelColor(used / 0.9f))
            Spacer(Modifier.height(6.dp))
            Text(
                "${(used * 100).toInt()}% of your total credit is in use",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CardPanel(s: CardSummary, onEdit: () -> Unit) {
    val card = s.card
    SectionCard(modifier = Modifier.alpha(if (card.hidden) 0.55f else 1f), contentPadding = PaddingValues(14.dp)) {
        // Card face
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.9f)
                .clip(RoundedCornerShape(20.dp))
                .background(cardBrush(card))
                .clickable(onClick = onEdit)
                .padding(18.dp),
        ) {
            Column(Modifier.align(Alignment.TopStart)) {
                Text(card.bank, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                card.nickname?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.75f))
                }
            }
            Text(
                when {
                    card.isAccount -> "BANK A/C · UPI"
                    card.isCredit -> "CREDIT"
                    else -> "DEBIT"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.TopEnd),
            )
            Column(Modifier.align(Alignment.BottomStart)) {
                Text(
                    if (card.isAccount) "Paid this month" else "Available",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f),
                )
                Text(
                    if (card.isAccount) Money.format(s.monthSpend) else s.available?.let { Money.format(it) } ?: "—",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                )
            }
            Text(
                "•••• ${card.last4}",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }

        Column(Modifier.padding(horizontal = 4.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (card.hidden) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VisibilityOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text("Hidden — not counted anywhere", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (card.isCredit && !card.isAccount) CreditLimitLines(s)
            val util = s.utilization
            if (util != null) {
                Column {
                    Text(
                        "${(util * 100).toInt()}% of your limit is in use",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    ProgressTrack(util, levelColor(util / 0.9f))
                    if (util > 0.3f) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tip: staying under 30% helps your credit score.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (card.isAccount) {
                Text(
                    "UPI and other payments from this bank account. Card bill payments and bank transfers aren't counted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                InfoLine("This billing cycle", "${Money.format(s.cycleSpend)}  ·  since ${s.cycleStart.format(Fmt.dayMonth)}")
                InfoLine("This month", Money.format(s.monthSpend))
            }

            if (card.isCredit) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Next bill", style = MaterialTheme.typography.bodyMedium)
                        val dueText = s.dueDate?.format(Fmt.weekdayDayMonth) ?: "Set a due day"
                        val amounts = listOfNotNull(
                            card.statementTotalDue?.let { "Total ${Money.format(it)}" },
                            card.statementMinDue?.let { "Min ${Money.format(it)}" },
                        ).joinToString(" · ")
                        Text(
                            listOf(dueText, amounts).filter { it.isNotEmpty() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (s.paidSinceStatement > 0) {
                            Text(
                                "Paid so far: ${Money.format(s.paidSinceStatement)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DuePill(s, onDark = false)
                }
            }

            FilledTonalButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (card.isAccount) "Edit account" else "Edit card")
            }
        }
    }
}

/** Total limit, used and available, where Available = Total − Used. */
@Composable
private fun CreditLimitLines(s: CardSummary) {
    val card = s.card
    val limit = card.creditLimit
    val available = s.available
    InfoLine("Total credit limit", limit?.let { Money.format(it, true) } ?: "Not set · tap Edit card")
    if (limit != null && available != null) InfoLine("Used", Money.format(limit - available, true))
    InfoLine("Available", available?.let { Money.format(it, true) } ?: "Not known yet")
    val asOf = card.availableUpdatedAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
    Text(
        buildString {
            if (asOf != null) append("Available is the bank's figure from ${asOf.format(Fmt.dayMonth)}, minus spends since then. ")
            if (limit == null) append("Banks don't send the total limit by SMS, so add it once in Edit card.")
        }.trim(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CardEditDialog(
    card: CardEntity,
    isNew: Boolean,
    available: Long? = null,
    onDismiss: () -> Unit,
    onSave: (CardEntity) -> Unit,
) {
    var bank by remember { mutableStateOf(card.bank) }
    var last4 by remember { mutableStateOf(card.last4) }
    var nickname by remember { mutableStateOf(card.nickname ?: "") }
    var limitText by remember { mutableStateOf(card.creditLimit?.let { Money.toInput(it) } ?: "") }
    var statementDay by remember { mutableStateOf(card.statementDay?.toString() ?: "") }
    var dueDay by remember { mutableStateOf(card.dueDay?.toString() ?: "") }
    var isCredit by remember { mutableStateOf(card.isCredit) }
    var hidden by remember { mutableStateOf(card.hidden) }
    val availableInitial = available?.let { Money.toInput(it) } ?: ""
    var availableText by remember { mutableStateOf(availableInitial) }

    fun day(s: String): Int? = s.toIntOrNull()?.takeIf { it in 1..31 }
    val valid = (!isNew || (bank.isNotBlank() && last4.length == 4)) &&
        (statementDay.isBlank() || day(statementDay) != null) &&
        (dueDay.isBlank() || day(dueDay) != null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add card" else "Edit ${card.displayName()}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isNew) {
                    OutlinedTextField(bank, { bank = it }, label = { Text("Bank (e.g. HDFC Bank)") }, singleLine = true)
                    OutlinedTextField(
                        last4,
                        { v -> last4 = v.filter { it.isDigit() }.take(4) },
                        label = { Text("Last 4 digits") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                OutlinedTextField(nickname, { nickname = it }, label = { Text("Nickname (optional)") }, singleLine = true)
                if (isCredit) {
                    OutlinedTextField(
                        limitText,
                        { v -> limitText = v.filter { it.isDigit() || it == '.' } },
                        label = { Text("Credit limit (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            statementDay,
                            { v -> statementDay = v.filter { it.isDigit() }.take(2) },
                            label = { Text("Statement day") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            dueDay,
                            { v -> dueDay = v.filter { it.isDigit() }.take(2) },
                            label = { Text("Due day") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        "Day of the month (1–31). Filled in automatically once a statement SMS arrives.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        availableText,
                        { v -> availableText = v.filter { it.isDigit() || it == '.' } },
                        label = { Text("Available limit now (₹)") },
                        supportingText = { Text("Correct it from your bank app if it's off. Spends after this are subtracted.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
                if (card.isAccount) {
                    ToggleRow("Don't count this account", "Its UPI and bank payments won't be counted", hidden) { hidden = it }
                } else {
                    ToggleRow("Credit card", "Turn off for debit cards", isCredit) { isCredit = it }
                    ToggleRow("Hide this card", "Its spends won't be counted", hidden) { hidden = it }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(
                    card.copy(
                        bank = bank.trim(),
                        last4 = last4,
                        nickname = nickname.trim().ifBlank { null },
                        creditLimit = if (isCredit) Money.parseToPaise(limitText)?.takeIf { it > 0 } else null,
                        statementDay = day(statementDay),
                        dueDay = day(dueDay),
                        isCredit = isCredit,
                        hidden = hidden,
                    ).let { c ->
                        // A corrected available limit becomes the new starting point for the estimate.
                        val newAvailable = Money.parseToPaise(availableText)
                        if (isCredit && availableText != availableInitial && newAvailable != null) {
                            c.copy(availableLimit = newAvailable, availableUpdatedAt = System.currentTimeMillis())
                        } else {
                            c
                        }
                    },
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}


package com.cardtrack.ui.transactions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cardtrack.data.CardEntity
import com.cardtrack.data.Channel
import com.cardtrack.data.MerchantScope
import com.cardtrack.data.TransactionEntity
import com.cardtrack.data.TxnType
import com.cardtrack.data.displayName
import com.cardtrack.data.shortName
import com.cardtrack.domain.Categorizer
import com.cardtrack.domain.Category
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import com.cardtrack.ui.components.SegmentedControl
import com.cardtrack.ui.theme.AppColors
import com.cardtrack.ui.theme.color
import com.cardtrack.ui.theme.icon
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Bottom sheet to add a manual spend ([initial] = null) or edit an existing transaction. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionSheet(
    initial: TransactionEntity?,
    cards: List<CardEntity>,
    onDismiss: () -> Unit,
    onSave: (TransactionEntity, MerchantScope) -> Unit,
    onDelete: ((TransactionEntity) -> Unit)? = null,
) {
    val zone = ZoneId.systemDefault()
    val isNew = initial == null
    val activeCards = cards.filter { !it.hidden }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var amountText by remember { mutableStateOf(initial?.let { Money.toInput(it.amount) } ?: "") }
    var merchant by remember { mutableStateOf(initial?.merchant ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: TxnType.SPEND) }
    var category by remember { mutableStateOf(initial?.category ?: Category.OTHERS) }
    var categoryTouched by remember { mutableStateOf(!isNew) }
    var cardId by remember { mutableStateOf(initial?.cardId ?: activeCards.firstOrNull()?.id) }
    var date by remember {
        mutableStateOf(initial?.let { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() } ?: LocalDate.now())
    }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var excluded by remember { mutableStateOf(initial?.excluded ?: false) }
    var applyToMerchant by remember { mutableStateOf(true) }
    var applyExclude by remember { mutableStateOf(true) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showSms by remember { mutableStateOf(false) }

    val amount = Money.parseToPaise(amountText)
    val valid = amount != null && amount > 0 && merchant.isNotBlank()
    val dateEditable = initial == null || !initial.fromSms
    val categoryChanged = initial != null && category != initial.category
    val excludedChanged = initial != null && excluded != initial.excluded

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        ) {
            Text(if (isNew) "Add a spend" else "Transaction", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))

            SegmentedControl(
                options = TxnType.entries,
                selected = type,
                label = {
                    when (it) {
                        TxnType.SPEND -> "Spend"
                        TxnType.REFUND -> "Refund"
                        TxnType.PAYMENT -> "Bill paid"
                    }
                },
                onSelect = { type = it },
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = amountText,
                onValueChange = { v -> amountText = v.filter { it.isDigit() || it == '.' } },
                label = { Text("Amount (₹)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = merchant,
                onValueChange = {
                    merchant = it
                    if (!categoryTouched) category = Categorizer.categorize(it)
                },
                label = { Text(if (type == TxnType.PAYMENT) "Description" else "Merchant") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardPicker(cards, cardId, { cardId = it }, Modifier.weight(1f))
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    enabled = dateEditable,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Event, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(date.format(Fmt.dayMonthYear), maxLines = 1)
                }
            }

            if (type != TxnType.PAYMENT) {
                Spacer(Modifier.height(18.dp))
                Text("Category", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Category.entries.forEach { c ->
                        FilterChip(
                            selected = category == c,
                            onClick = {
                                category = c
                                categoryTouched = true
                            },
                            label = { Text(c.label) },
                            leadingIcon = {
                                Icon(c.icon, contentDescription = null, tint = c.color, modifier = Modifier.size(18.dp))
                            },
                        )
                    }
                }
                if (categoryChanged) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { applyToMerchant = !applyToMerchant },
                    ) {
                        Checkbox(checked = applyToMerchant, onCheckedChange = { applyToMerchant = it })
                        Text(
                            "Always use ${category.label} for ${merchant.trim()}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                // A "Don't count" spend is listed on the dashboard by its note, so say so.
                label = {
                    Text(if (excluded && type != TxnType.PAYMENT) "Note, e.g. Rent (shown on the dashboard)" else "Note (optional)")
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            val isBill = type == TxnType.PAYMENT
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Don't count in spending", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (isBill) {
                            "Card bill payments are never counted: the purchases they pay for already are."
                        } else {
                            "For rent, money sent to family, wallet loads or spends someone paid you back"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // A bill payment is always left out of spending, so its switch stays on.
                Switch(checked = excluded || isBill, onCheckedChange = { excluded = it }, enabled = !isBill)
            }
            if (excludedChanged && type != TxnType.PAYMENT) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { applyExclude = !applyExclude },
                ) {
                    Checkbox(checked = applyExclude, onCheckedChange = { applyExclude = it })
                    Text(
                        if (excluded) "Never count payments to ${merchant.trim()}" else "Count all payments to ${merchant.trim()} again",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            val raw = initial?.rawSms
            if (raw != null) {
                TextButton(onClick = { showSms = !showSms }) {
                    Text(if (showSms) "Hide original SMS" else "View original SMS")
                }
                if (showSms) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(raw, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (initial != null && onDelete != null) {
                    OutlinedButton(
                        onClick = { onDelete(initial) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger),
                        modifier = Modifier.weight(1f),
                    ) { Text("Delete") }
                }
                Button(
                    enabled = valid,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val originalDate = initial?.let { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
                        val timestamp = if (initial != null && date == originalDate) {
                            initial.timestamp
                        } else {
                            val time = if (date == LocalDate.now()) LocalTime.now() else LocalTime.NOON
                            date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                        }
                        val base = initial ?: TransactionEntity(
                            amount = 0L,
                            type = type,
                            timestamp = timestamp,
                            cardId = null,
                            merchant = "",
                            category = category,
                            channel = Channel.MANUAL,
                        )
                        val result = base.copy(
                            amount = amount ?: 0L,
                            type = type,
                            timestamp = timestamp,
                            cardId = cardId,
                            merchant = merchant.trim(),
                            category = category,
                            note = note.trim().ifBlank { null },
                            excluded = excluded || type == TxnType.PAYMENT,
                        )
                        onSave(
                            result,
                            MerchantScope(category = categoryChanged && applyToMerchant, exclude = excludedChanged && applyExclude),
                        )
                    },
                ) { Text(if (isNew) "Add" else "Save") }
            }
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        val picked = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        if (!picked.isAfter(LocalDate.now())) date = picked
                    }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
private fun CardPicker(cards: List<CardEntity>, selected: Long?, onSelect: (Long?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.CreditCard, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                cards.firstOrNull { it.id == selected }?.shortName() ?: "No card",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("No card") }, onClick = { onSelect(null); open = false })
            cards.filter { !it.hidden || it.id == selected }.forEach { c ->
                DropdownMenuItem(text = { Text(c.displayName()) }, onClick = { onSelect(c.id); open = false })
            }
        }
    }
}

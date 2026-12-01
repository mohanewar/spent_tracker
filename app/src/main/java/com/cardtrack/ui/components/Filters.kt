package com.cardtrack.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.cardtrack.data.CardEntity
import com.cardtrack.data.PayMethod
import com.cardtrack.data.displayName
import com.cardtrack.data.matches
import com.cardtrack.domain.Period
import java.time.LocalDate

/** "‹ November 2026 ›" with an optional control on the right. Tapping the title jumps back to today. */
@Composable
fun PeriodNavigator(
    period: Period,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val isCurrent = period.contains(LocalDate.now())
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous")
        }
        Text(
            period.title(),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !isCurrent, onClick = onToday)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
        IconButton(onClick = onNext, enabled = !isCurrent) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next")
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/**
 * Picks what to show: everything, only credit cards, only UPI & bank (debit cards and accounts),
 * or one card / account.
 */
@Composable
fun SourceFilter(
    cards: List<CardEntity>,
    cardId: Long?,
    method: PayMethod?,
    onSelect: (cardId: Long?, method: PayMethod?) -> Unit,
) {
    val visible = cards.filter { !it.hidden }
    if (visible.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val selectedCard = visible.firstOrNull { it.id == cardId }
    val label = when {
        selectedCard != null -> (if (selectedCard.isAccount) "A/c " else "") + "••${selectedCard.last4}"
        method != null -> method.label
        else -> "All"
    }
    val icon = if (method == PayMethod.BANK || selectedCard?.isCredit == false || selectedCard?.isAccount == true) {
        Icons.Rounded.AccountBalance
    } else {
        Icons.Rounded.CreditCard
    }
    Box {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { open = true },
        ) {
            Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge)
                Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("All") }, onClick = { onSelect(null, null); open = false })
            val hasCredit = visible.any { PayMethod.CREDIT.matches(it) }
            val hasBank = visible.any { PayMethod.BANK.matches(it) }
            if (hasCredit && hasBank) {
                DropdownMenuItem(
                    text = { Text(PayMethod.CREDIT.label) },
                    leadingIcon = { Icon(Icons.Rounded.CreditCard, null) },
                    onClick = { onSelect(null, PayMethod.CREDIT); open = false },
                )
                DropdownMenuItem(
                    text = { Text(PayMethod.BANK.label) },
                    leadingIcon = { Icon(Icons.Rounded.AccountBalance, null) },
                    onClick = { onSelect(null, PayMethod.BANK); open = false },
                )
            }
            HorizontalDivider()
            visible.forEach { c ->
                DropdownMenuItem(text = { Text(c.displayName()) }, onClick = { onSelect(c.id, null); open = false })
            }
        }
    }
}

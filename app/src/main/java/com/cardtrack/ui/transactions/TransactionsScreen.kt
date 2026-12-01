package com.cardtrack.ui.transactions

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.cardtrack.data.CardEntity
import com.cardtrack.data.CsvExport
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.update
import com.cardtrack.ui.components.SegmentedControl
import com.cardtrack.ui.components.Refreshable
import com.cardtrack.ui.components.SourceFilter
import com.cardtrack.ui.components.PeriodNavigator
import com.cardtrack.domain.PeriodType
import com.cardtrack.domain.Period
import com.cardtrack.data.matches
import com.cardtrack.data.PayMethod
import com.cardtrack.data.MerchantScope
import com.cardtrack.data.Repository
import com.cardtrack.data.TransactionEntity
import com.cardtrack.data.TxnType
import com.cardtrack.data.net
import com.cardtrack.domain.Category
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import com.cardtrack.ui.components.EmptyState
import com.cardtrack.ui.components.ScreenHeader
import com.cardtrack.ui.components.TransactionRow
import com.cardtrack.ui.home.Insights
import com.cardtrack.ui.theme.color
import com.cardtrack.ui.theme.icon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class TypeFilter(val label: String) { ALL("All"), SPENDS("Spends"), REFUNDS("Refunds"), PAYMENTS("Bill payments") }

data class DayGroup(val date: LocalDate, val total: Long, val items: List<TransactionEntity>)

/** Everything the Activity list can be narrowed by. [period] null = all time. */
data class ActivityFilters(
    val query: String = "",
    val type: TypeFilter = TypeFilter.ALL,
    val category: Category? = null,
    val largestFirst: Boolean = false,
    val period: Period? = null,
    val cardId: Long? = null,
    val method: PayMethod? = null,
)

data class TxnListState(
    val loading: Boolean = true,
    val filters: ActivityFilters = ActivityFilters(),
    val groups: List<DayGroup> = emptyList(),
    /** Set when sorted by amount: one flat list, biggest first. */
    val largest: List<TransactionEntity>? = null,
    val cards: List<CardEntity> = emptyList(),
    val shownTotal: Long = 0,
    val shownCount: Int = 0,
    /** Every transaction the filters match, newest first: what an export contains. */
    val shown: List<TransactionEntity> = emptyList(),
)

class TransactionsViewModel(private val repo: Repository) : ViewModel() {
    private val filters = MutableStateFlow(ActivityFilters())

    val state: StateFlow<TxnListState> = combine(
        repo.allTransactions,
        repo.cards,
        filters,
        repo.settings.settings.map { it.includeNotCounted }.distinctUntilChanged(),
    ) { all, cards, f, includeNotCounted ->
        val visible = Insights.visibleTo(cards)
        val cardsById = cards.associateBy { it.id }
        val zone = ZoneId.systemDefault()
        val from = f.period?.startMillis(zone)
        val to = f.period?.endMillis(zone)
        val needle = f.query.trim().lowercase()
        val filtered = all.filter { tx ->
            val typeOk = when (f.type) {
                TypeFilter.ALL -> true
                TypeFilter.SPENDS -> tx.type == TxnType.SPEND
                TypeFilter.REFUNDS -> tx.type == TxnType.REFUND
                TypeFilter.PAYMENTS -> tx.type == TxnType.PAYMENT
            }
            val categoryOk = f.category == null || (tx.category == f.category && tx.type != TxnType.PAYMENT)
            val periodOk = from == null || to == null || tx.timestamp in from until to
            val sourceOk = (f.cardId == null || tx.cardId == f.cardId) &&
                (f.method == null || f.method.matches(tx.cardId?.let(cardsById::get)))
            val searchOk = needle.isEmpty() ||
                tx.merchant.lowercase().contains(needle) ||
                tx.note?.lowercase()?.contains(needle) == true ||
                Money.toInput(tx.amount).startsWith(needle)
            visible(tx) && typeOk && categoryOk && periodOk && sourceOk && searchOk
        }
        val groups = filtered
            .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
            .map { (day, items) -> DayGroup(day, items.sumOf { it.net(includeNotCounted) }, items) }
        TxnListState(
            loading = false,
            filters = f,
            groups = groups,
            largest = if (f.largestFirst) filtered.sortedByDescending { it.amount }.take(200) else null,
            cards = cards,
            shownTotal = filtered.sumOf { it.net(includeNotCounted) },
            shownCount = filtered.size,
            shown = filtered,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TxnListState())

    fun setQuery(q: String) = filters.update { it.copy(query = q) }
    fun setType(t: TypeFilter) = filters.update { it.copy(type = t) }
    fun toggleCategory(c: Category) = filters.update { it.copy(category = if (it.category == c) null else c) }
    fun toggleLargestFirst() = filters.update { it.copy(largestFirst = !it.largestFirst) }
    fun setSource(cardId: Long?, method: PayMethod?) = filters.update { it.copy(cardId = cardId, method = method) }

    /** null = all time; otherwise the current day / week / month / year (or the one being viewed). */
    fun setRange(type: PeriodType?) = filters.update { f ->
        if (type == null) return@update f.copy(period = null)
        val today = LocalDate.now()
        val anchor = f.period?.let { if (it.contains(today)) today else it.start } ?: today
        f.copy(period = Period.of(type, anchor))
    }

    fun previousPeriod() = filters.update { f -> f.copy(period = f.period?.previous()) }
    fun nextPeriod() = filters.update { f ->
        val p = f.period ?: return@update f
        if (p.contains(LocalDate.now())) f else f.copy(period = p.next())
    }
    fun jumpToToday() = filters.update { f -> f.copy(period = f.period?.let { Period.of(it.type, LocalDate.now()) }) }

    /** Filters coming from a tap on the dashboard. */
    fun apply(request: ActivityRequest) {
        filters.value = ActivityFilters(
            period = request.period,
            cardId = request.cardId,
            method = request.method,
            category = request.category,
        )
    }

    fun save(t: TransactionEntity, scope: MerchantScope) =
        viewModelScope.launch { repo.saveTransaction(t, scope) }

    fun delete(t: TransactionEntity) = viewModelScope.launch { repo.deleteTransaction(t) }

    // ---- Export: exactly the transactions shown with the current filters

    fun exportFileName(): String = CsvExport.fileName(state.value.filters.period)

    private fun csv(): Pair<String, Int> {
        val s = state.value
        return CsvExport.build(s.shown, s.cards.associateBy { it.id }, ZoneId.systemDefault()) to s.shown.size
    }

    /** Writes the CSV to the file picked in "Save to"; [onDone] gets a message for the user. */
    fun saveCsv(uri: Uri, onDone: (String) -> Unit) = viewModelScope.launch {
        val (text, count) = csv()
        onDone(
            try {
                repo.writeText(uri, text)
                "Saved ${Money.count(count, "transaction")}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't save: ${e.message ?: e::class.simpleName}"
            },
        )
    }

    /** A private copy of the CSV for the share sheet. */
    suspend fun shareableCsv(): Uri {
        val (text, _) = csv()
        return repo.shareableFile(exportFileName(), text)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(vm: TransactionsViewModel, request: ActivityRequest?, onRequestHandled: () -> Unit) {
    // A tap on the dashboard opens Activity with the same filters.
    LaunchedEffect(request) {
        if (request != null) {
            vm.apply(request)
            onRequestHandled()
        }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val f = state.filters
    var editing by remember { mutableStateOf<TransactionEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.saveCsv(uri) { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    val cardsById = remember(state.cards) { state.cards.associateBy { it.id } }
    val today = LocalDate.now()

    Refreshable {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ScreenHeader(
                    title = "Activity",
                    subtitle = "${state.shownCount} transactions · ${Money.format(state.shownTotal)} spent",
                ) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
                        IconButton(onClick = { exporting = true }, enabled = state.shownCount > 0) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = "Export to Excel")
                        }
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = f.query,
                    onValueChange = vm::setQuery,
                    placeholder = { Text("Search merchant, note or amount") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (f.query.isNotEmpty()) {
                            IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Rounded.Close, contentDescription = "Clear") }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                SegmentedControl(
                    options = listOf<PeriodType?>(null) + PeriodType.entries,
                    selected = f.period?.type,
                    label = { it?.label ?: "All" },
                    onSelect = vm::setRange,
                )
            }
            item {
                val p = f.period
                if (p != null) {
                    PeriodNavigator(p, vm::previousPeriod, vm::nextPeriod, vm::jumpToToday) {
                        SourceFilter(state.cards, f.cardId, f.method, vm::setSource)
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("All time", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp))
                        Spacer(Modifier.weight(1f))
                        SourceFilter(state.cards, f.cardId, f.method, vm::setSource)
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = state.largest != null,
                            onClick = vm::toggleLargestFirst,
                            label = { Text("Largest first") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        )
                    }
                    items(TypeFilter.entries) { t ->
                        FilterChip(selected = f.type == t, onClick = { vm.setType(t) }, label = { Text(t.label) })
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Category.entries) { c ->
                        FilterChip(
                            selected = f.category == c,
                            onClick = { vm.toggleCategory(c) },
                            label = { Text(c.label) },
                            leadingIcon = { Icon(c.icon, contentDescription = null, tint = c.color, modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            }

            if (!state.loading && state.groups.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                        title = if (f.query.isEmpty() && f.category == null) "No transactions yet" else "Nothing matches",
                        message = "Card spends from your bank SMS appear here. Tap “Add spend” for cash or anything the SMS missed.",
                    )
                }
            }

            state.largest?.let { list ->
                if (list.isNotEmpty()) item(key = "largest") {
                    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                            list.forEach { t ->
                                TransactionRow(t, t.cardId?.let(cardsById::get), onClick = { editing = t }, showTime = false, showDate = true)
                            }
                        }
                    }
                }
            }

            if (state.largest == null) state.groups.forEach { g ->
                item(key = "h-${g.date}") {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(dayLabel(g.date, today), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text(
                            Money.format(g.total),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                item(key = "g-${g.date}") {
                    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                            g.items.forEach { t ->
                                TransactionRow(t, t.cardId?.let(cardsById::get), onClick = { editing = t })
                            }
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { adding = true },
            icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
            text = { Text("Add spend") },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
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
    if (adding) {
        TransactionSheet(
            initial = null,
            cards = state.cards,
            onDismiss = { adding = false },
            onSave = { t, _ -> vm.save(t, MerchantScope()); adding = false },
        )
    }
    if (exporting) {
        ExportDialog(
            count = state.shownCount,
            onDismiss = { exporting = false },
            onSave = {
                exporting = false
                saveCsvLauncher.launch(vm.exportFileName())
            },
            onShare = {
                exporting = false
                scope.launch {
                    val uri = vm.shareableCsv()
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("text/csv")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(vm.exportFileName(), uri)
                    context.startActivity(Intent.createChooser(send, "Share ${vm.exportFileName()}"))
                }
            },
        )
    }
}

/** Export what's on screen to a CSV for Excel or Google Sheets: save it, or share it to another app. */
@Composable
private fun ExportDialog(count: Int, onDismiss: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.FileDownload, contentDescription = null) },
        title = { Text("Export to Excel") },
        text = {
            Column {
                Text(
                    "${Money.count(count, "transaction")}, exactly as filtered here, as a CSV file for Excel or Google Sheets. " +
                        "Its \"Counted amount\" column leaves out card bill payments and Don't count spends.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    "Anyone who gets this file can see these transactions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onSave) { Text("Save to phone") }
                TextButton(onClick = onShare) { Text("Share") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun dayLabel(d: LocalDate, today: LocalDate): String = when {
    d == today -> "Today"
    d == today.minusDays(1) -> "Yesterday"
    d.year == today.year -> d.format(Fmt.weekdayDayMonth)
    else -> d.format(Fmt.fullDate)
}

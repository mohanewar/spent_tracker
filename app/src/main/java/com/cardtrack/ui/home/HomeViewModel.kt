package com.cardtrack.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cardtrack.data.AppSettings
import com.cardtrack.data.ImportResult
import com.cardtrack.data.MerchantScope
import com.cardtrack.data.PayMethod
import com.cardtrack.data.Repository
import com.cardtrack.data.TransactionEntity
import com.cardtrack.domain.Period
import com.cardtrack.domain.PeriodType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

sealed interface ImportStatus {
    data object Idle : ImportStatus
    data class Running(val recheck: Boolean = false) : ImportStatus
    data class Done(val result: ImportResult) : ImportStatus
}

class HomeViewModel(private val repo: Repository) : ViewModel() {

    private val filter = MutableStateFlow(HomeFilter())
    private val zone = ZoneId.systemDefault()
    private val recentFrom = LocalDate.now().minusDays(62).atStartOfDay(zone).toInstant().toEpochMilli()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val periodTx = filter.flatMapLatest { f ->
        repo.transactionsBetween(f.period.previous().startMillis(zone), f.period.endMillis(zone)).map { f to it }
    }

    val state: StateFlow<HomeState> = combine(
        periodTx,
        repo.transactionsBetween(recentFrom, Long.MAX_VALUE),
        repo.cards,
        repo.budgets,
        repo.settings.settings.map { it.includeNotCounted }.distinctUntilChanged(),
    ) { (f, ptx), rtx, cards, budgets, includeNotCounted ->
        Insights.home(f.copy(includeNotCounted = includeNotCounted), ptx, rtx, cards, budgets)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    val settings: StateFlow<AppSettings> =
        repo.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings(importDone = true))

    val unread: StateFlow<Int> = repo.unreadEvents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _import = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val importStatus: StateFlow<ImportStatus> = _import.asStateFlow()

    fun setPeriodType(type: PeriodType) = filter.update { f ->
        val today = LocalDate.now()
        val anchor = if (f.period.contains(today)) today else f.period.start
        f.copy(period = Period.of(type, anchor))
    }

    fun previousPeriod() = filter.update { it.copy(period = it.period.previous()) }

    fun nextPeriod() = filter.update { f ->
        if (f.period.contains(LocalDate.now())) f else f.copy(period = f.period.next())
    }

    fun jumpToToday() = filter.update { it.copy(period = Period.of(it.period.type, LocalDate.now())) }

    fun setSource(cardId: Long?, method: PayMethod?) = filter.update { it.copy(cardId = cardId, method = method) }

    /** "Show all spending" switch; saved, and Activity's totals follow it too. */
    fun setIncludeNotCounted(on: Boolean) = viewModelScope.launch {
        repo.settings.update { it.copy(includeNotCounted = on) }
    }

    private var lastSeenDay = LocalDate.now()

    /** Called when the app comes back to the foreground: a new day moves "Today" / "This week" along. */
    fun onResume() {
        val today = LocalDate.now()
        if (today != lastSeenDay) {
            val wasCurrent = filter.value.period.contains(lastSeenDay)
            lastSeenDay = today
            if (wasCurrent) jumpToToday()
        }
    }

    init {
        // Messages imported with older rules get read again once, so wrong amounts disappear.
        viewModelScope.launch { if (repo.needsRecheck()) recheck() }
    }

    fun importInbox(months: Int = 6) {
        if (_import.value is ImportStatus.Running) return
        viewModelScope.launch {
            _import.value = ImportStatus.Running()
            _import.value = ImportStatus.Done(repo.importInbox(months))
        }
    }

    fun recheck() {
        if (_import.value is ImportStatus.Running) return
        viewModelScope.launch {
            _import.value = ImportStatus.Running(recheck = true)
            _import.value = ImportStatus.Done(repo.recheckMessages())
        }
    }

    fun dismissImport() {
        _import.value = ImportStatus.Idle
    }

    fun save(t: TransactionEntity, scope: MerchantScope) =
        viewModelScope.launch { repo.saveTransaction(t, scope) }

    fun delete(t: TransactionEntity) = viewModelScope.launch { repo.deleteTransaction(t) }
}

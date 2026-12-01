package com.cardtrack.ui.inbox

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.cardtrack.data.AppEventEntity
import com.cardtrack.data.EventKind
import com.cardtrack.data.Repository
import com.cardtrack.sms.SmsParser
import com.cardtrack.ui.components.EmptyState
import com.cardtrack.ui.components.IconBadge
import com.cardtrack.ui.theme.AppColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class InboxFilter(val label: String) {
    ALL("All"),
    SMS("SMS not understood"),
    PROBLEMS("Problems"),
    ERRORS("Errors"),
}

data class InboxState(
    val loading: Boolean = true,
    val filter: InboxFilter = InboxFilter.ALL,
    val all: List<AppEventEntity> = emptyList(),
    val shown: List<AppEventEntity> = emptyList(),
    /** Unread when the screen was opened; they keep their dot during this visit. */
    val newIds: Set<Long> = emptySet(),
)

class InboxViewModel(private val repo: Repository) : ViewModel() {
    private val filter = MutableStateFlow(InboxFilter.ALL)
    private val newIds = MutableStateFlow<Set<Long>>(emptySet())

    val state: StateFlow<InboxState> = combine(repo.events, filter, newIds) { events, f, fresh ->
        InboxState(
            loading = false,
            filter = f,
            all = events,
            shown = events.filter { it.kind in f.kinds() },
            newIds = fresh,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InboxState())

    init {
        viewModelScope.launch {
            newIds.value = repo.events.first().filter { !it.isRead }.map { it.id }.toSet()
            repo.markEventsRead()
        }
    }

    fun setFilter(f: InboxFilter) { filter.value = f }
    fun dismiss(id: Long) = viewModelScope.launch { repo.dismissEvent(id) }
    fun clearAll() = viewModelScope.launch { repo.clearEvents() }
}

private fun InboxFilter.kinds(): Set<EventKind> = when (this) {
    InboxFilter.ALL -> EventKind.entries.toSet()
    InboxFilter.SMS -> setOf(EventKind.UNREADABLE_SMS)
    InboxFilter.PROBLEMS -> setOf(EventKind.WARNING)
    InboxFilter.ERRORS -> setOf(EventKind.ERROR)
}

private val whenFmt = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

private fun AppEventEntity.timeText(): String =
    Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).format(whenFmt)

private fun appVersion(context: Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
}.getOrNull() ?: "?"

/** Plain-text report to paste into a chat or email. */
private fun AppEventEntity.report(version: String): String = buildString {
    appendLine("Spent Tracker report")
    appendLine("App $version · SMS rules v${SmsParser.VERSION} · Android ${Build.VERSION.RELEASE}")
    appendLine(
        "Type: " + when (kind) {
            EventKind.UNREADABLE_SMS -> "SMS not understood"
            EventKind.WARNING -> "Problem"
            EventKind.ERROR -> "Error"
        },
    )
    appendLine("When: ${timeText()}")
    appendLine("What: $title")
    appendLine("Why: $message")
    sender?.let { appendLine("Sender: $it") }
    sms?.let { appendLine("SMS:\n$it") }
    details?.let { appendLine("Details:\n$it") }
}.trim()

@Composable
fun InboxScreen(vm: InboxViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var confirmClear by remember { mutableStateOf(false) }

    fun copy(text: String, what: String) {
        clipboard.setText(AnnotatedString(text))
        // Android 13+ shows its own "Copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, "$what copied", Toast.LENGTH_SHORT).show()
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(4.dp))
                Text("Notifications", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            }
        }
        item {
            Text(
                "SMS Spent Tracker couldn't understand, transactions saved with a problem, and errors. " +
                    "Tap Copy and send it to whoever maintains the app so it can be fixed.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.all.isNotEmpty()) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val version = appVersion(context)
                    FilledTonalButton(
                        onClick = {
                            val list = state.shown.take(30)
                            copy(list.joinToString("\n\n-----\n\n") { it.report(version) }, "${list.size} reports")
                        },
                        enabled = state.shown.isNotEmpty(),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Copy all")
                    }
                    TextButton(onClick = { confirmClear = true }) { Text("Clear all") }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(InboxFilter.entries) { f ->
                        val n = state.all.count { it.kind in f.kinds() }
                        FilterChip(
                            selected = state.filter == f,
                            onClick = { vm.setFilter(f) },
                            label = { Text(if (f == InboxFilter.ALL) f.label else "${f.label} ($n)") },
                        )
                    }
                }
            }
        }

        if (!state.loading && state.shown.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Rounded.NotificationsNone,
                    title = if (state.all.isEmpty()) "All clear" else "Nothing here",
                    message = if (state.all.isEmpty()) {
                        "Every card SMS so far was understood and nothing has gone wrong. " +
                            "If something does, it'll show up here."
                    } else {
                        "No items of this type."
                    },
                )
            }
        }

        items(state.shown, key = { it.id }) { e ->
            EventCard(
                e = e,
                isNew = e.id in state.newIds,
                onCopy = { copy(e.report(appVersion(context)), "Report") },
                onDismiss = { vm.dismiss(e.id) },
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all notifications?") },
            text = { Text("This only clears this list. Your transactions aren't changed.") },
            confirmButton = { TextButton(onClick = { vm.clearAll(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun EventCard(e: AppEventEntity, isNew: Boolean, onCopy: () -> Unit, onDismiss: () -> Unit) {
    val (icon: ImageVector, tint: Color) = when (e.kind) {
        EventKind.UNREADABLE_SMS -> Icons.Rounded.Sms to MaterialTheme.colorScheme.primary
        EventKind.WARNING -> Icons.Rounded.WarningAmber to AppColors.Warning
        EventKind.ERROR -> Icons.Rounded.ErrorOutline to AppColors.Danger
    }
    var showDetails by rememberSaveable(e.id) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon, tint)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.title, style = MaterialTheme.typography.titleSmall)
                    Text(e.timeText(), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                if (isNew) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(e.message, style = MaterialTheme.typography.bodyMedium)

            e.sms?.let { sms ->
                Spacer(Modifier.height(10.dp))
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        e.sender?.let {
                            Text("From $it", style = MaterialTheme.typography.labelMedium, color = muted)
                            Spacer(Modifier.height(4.dp))
                        }
                        SelectionContainer { Text(sms, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            e.details?.let { details ->
                TextButton(onClick = { showDetails = !showDetails }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(if (showDetails) "Hide technical details" else "Show technical details")
                }
                if (showDetails) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        SelectionContainer {
                            Text(
                                details,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Dismiss") }
                Spacer(Modifier.width(4.dp))
                FilledTonalButton(onClick = onCopy) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Copy")
                }
            }
        }
    }
}

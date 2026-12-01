package com.cardtrack.ui.settings

import androidx.compose.foundation.text.selection.SelectionContainer
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.cardtrack.Permissions
import com.cardtrack.data.AppSettings
import com.cardtrack.data.BackupData
import com.cardtrack.data.BackupException
import com.cardtrack.data.Repository
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import com.cardtrack.sms.Verdict
import com.cardtrack.sms.SmsKind
import com.cardtrack.ui.components.IconBadge
import com.cardtrack.ui.components.SectionCard
import com.cardtrack.ui.components.SegmentedControl
import com.cardtrack.ui.home.ImportStatus
import com.cardtrack.ui.theme.AppColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val repo: Repository) : ViewModel() {
    val settings: StateFlow<AppSettings> =
        repo.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _import = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val importStatus: StateFlow<ImportStatus> = _import.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) = viewModelScope.launch { repo.settings.update(transform) }

    fun importInbox(months: Int) {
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

    fun testParse(text: String): Verdict = repo.testParse(text)

    fun addFromText(text: String, onDone: (Boolean) -> Unit) = viewModelScope.launch { onDone(repo.addFromText(text)) }

    // ---- Backup & restore

    private val _backup = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val backupUi: StateFlow<BackupUi> = _backup.asStateFlow()

    /** Kept only while the "Save to" picker is open. */
    private var newPassword: CharArray? = null

    fun setBackupPassword(password: CharArray) {
        newPassword?.fill(' ')
        newPassword = password
    }

    /** [uri] is the file picked in "Save to"; null if the picker was cancelled. */
    fun backup(uri: Uri?) {
        val password = newPassword ?: return
        newPassword = null
        if (uri == null) {
            password.fill(' ')
            return
        }
        viewModelScope.launch {
            _backup.value = BackupUi.Busy("Backing up…")
            _backup.value = try {
                val d = repo.backup(uri, password)
                BackupUi.Result(
                    "Backed up ${Money.count(d.transactions.size, "transaction")} and " +
                        "${Money.count(d.cards.size, "card or account", "cards and accounts")}.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupUi.Result("Backup failed: ${e.message ?: e::class.simpleName}", error = true)
            } finally {
                password.fill(' ')
            }
        }
    }

    fun pickedRestoreFile(uri: Uri?) {
        uri ?: return
        viewModelScope.launch {
            _backup.value = if (repo.isBackupFile(uri)) {
                BackupUi.AskPassword(uri)
            } else {
                BackupUi.Result("That file isn't a Spent Tracker backup.", error = true)
            }
        }
    }

    fun unlock(uri: Uri, password: CharArray) {
        viewModelScope.launch {
            _backup.value = BackupUi.Busy("Opening the backup…")
            _backup.value = try {
                BackupUi.ConfirmRestore(repo.openBackup(uri, password))
            } catch (e: BackupException) {
                if (e.wrongPassword) BackupUi.AskPassword(uri, e.message) else BackupUi.Result(e.message.orEmpty(), error = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupUi.Result("Couldn't read the backup: ${e.message ?: e::class.simpleName}", error = true)
            } finally {
                password.fill(' ')
            }
        }
    }

    fun restore(data: BackupData) {
        viewModelScope.launch {
            _backup.value = BackupUi.Busy("Restoring…")
            _backup.value = try {
                repo.restore(data)
                BackupUi.Result(
                    "Restored ${Money.count(data.transactions.size, "transaction")} from the backup of " +
                        "${formatBackupTime(data.createdAt)}.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupUi.Result("Restore failed: ${e.message ?: e::class.simpleName}", error = true)
            }
        }
    }

    fun dismissBackup() {
        _backup.value = BackupUi.Idle
    }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val importStatus by vm.importStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var hasSms by remember { mutableStateOf(Permissions.hasSms(context)) }
    var hasNotif by remember { mutableStateOf(Permissions.hasNotifications(context)) }
    LifecycleResumeEffect(Unit) {
        hasSms = Permissions.hasSms(context)
        hasNotif = Permissions.hasNotifications(context)
        onPauseOrDispose { }
    }
    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasSms = Permissions.hasSms(context)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasNotif = Permissions.hasNotifications(context)
    }
    val openAppSettings = {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(4.dp))
                Text("Settings", style = MaterialTheme.typography.headlineMedium)
            }
        }

        item {
            SectionCard(title = "Permissions") {
                PermissionRow(
                    icon = Icons.Rounded.Sms,
                    title = "Read card SMS",
                    subtitle = "Logs each spend the moment your bank's SMS arrives",
                    granted = hasSms,
                    onAllow = { smsLauncher.launch(Permissions.sms) },
                    onOpenSettings = openAppSettings,
                )
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                PermissionRow(
                    icon = Icons.Rounded.Notifications,
                    title = "Notifications",
                    subtitle = "Spend summaries, limit alerts and bill reminders",
                    granted = hasNotif,
                    onAllow = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenSettings = openAppSettings,
                )
            }
        }

        item { ImportCard(hasSms, importStatus, vm::importInbox, vm::recheck) }

        item {
            SectionCard(title = "Alerts") {
                Text(
                    "Warn me at ${settings.alertThreshold}% of a limit",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "A second alert always fires when you cross 100%.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                var sliderValue by remember(settings.alertThreshold) { mutableStateOf(settings.alertThreshold.toFloat()) }
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    onValueChangeFinished = { vm.update { s -> s.copy(alertThreshold = sliderValue.toInt()) } },
                    valueRange = 50f..95f,
                    steps = 8,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    "Notify on every card spend",
                    "Amount, available limit and month-to-date total",
                    settings.notifyEveryTxn,
                ) { v -> vm.update { it.copy(notifyEveryTxn = v) } }
                Spacer(Modifier.height(12.dp))
                SwitchRow(
                    "Credit usage alerts",
                    "When a card crosses 30%, 50%, 75% or 90% of its limit",
                    settings.utilizationAlerts,
                ) { v -> vm.update { it.copy(utilizationAlerts = v) } }
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text("Bill reminder", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Also reminds you the day before and on the due date.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                SegmentedControl(
                    options = listOf(2, 3, 5, 7),
                    selected = settings.billReminderDays,
                    label = { "$it days" },
                    onSelect = { d -> vm.update { it.copy(billReminderDays = d) } },
                )
            }
        }

        item {
            SectionCard(title = "Security") {
                SwitchRow(
                    "Hide from screenshots & recent apps",
                    "Blocks screenshots and the app-switcher preview. Turn off if you want to screenshot your spending.",
                    settings.secureScreen,
                ) { v -> vm.update { it.copy(secureScreen = v) } }
            }
        }

        item { BackupCard(vm, settings.lastBackupAt) }

        item { TestSmsCard(vm) }

        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.padding(18.dp)) {
                    Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Private by design", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Spent Tracker has no internet permission. Your messages and spending data are stored only on this phone " +
                                "and are never uploaded. OTPs and personal messages are ignored.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item { DeveloperFooter() }
    }
}

@Composable
private fun DeveloperFooter() {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.0"
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "Spent Tracker v$version",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Developed by Mohan Eswar",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // Shown as text, not a mailto link, so it's reliable and copyable.
        SelectionContainer {
            Text(
                "defjammohan@gmail.com",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, if (granted) AppColors.Success else MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = "Allowed", tint = AppColors.Success)
        } else {
            Column(horizontalAlignment = Alignment.End) {
                FilledTonalButton(onClick = onAllow) { Text("Allow") }
                TextButton(onClick = onOpenSettings) { Text("App settings", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ImportCard(hasSms: Boolean, status: ImportStatus, onImport: (Int) -> Unit, onRecheck: () -> Unit) {
    var months by remember { mutableIntStateOf(6) }
    SectionCard(title = "Scan past messages", subtitle = "Rebuild your history from SMS already on the phone. Duplicates are skipped.") {
        SegmentedControl(
            options = listOf(1, 3, 6, 12),
            selected = months,
            label = { if (it == 12) "1 year" else "$it mo" },
            onSelect = { months = it },
        )
        Spacer(Modifier.height(10.dp))
        when (status) {
            is ImportStatus.Running -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(if (status.recheck) "Re-checking…" else "Scanning…", style = MaterialTheme.typography.bodyMedium)
            }
            is ImportStatus.Done -> {
                val r = status.result
                Text(
                    when {
                        r.error != null -> r.error
                        r.previous != null -> "Re-checked: ${r.previous} → ${r.added} card transactions."
                        else -> "Done: ${r.added} new card transactions from ${r.scanned} messages."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (r.error != null) AppColors.Danger else MaterialTheme.colorScheme.onSurface,
                )
            }
            ImportStatus.Idle -> Unit
        }
        Spacer(Modifier.height(6.dp))
        val busy = status is ImportStatus.Running
        Button(
            onClick = { onImport(months) },
            enabled = hasSms && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.History, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (hasSms) "Scan now" else "Allow SMS access first")
        }
        if (hasSms) {
            OutlinedButton(onClick = onRecheck, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Re-check all imported messages")
            }
            Text(
                "Reads every imported SMS again with the latest rules. Spends you edited or added yourself are kept; " +
                    "ones you deleted stay deleted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TestSmsCard(vm: SettingsViewModel) {
    var text by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(false) }
    var verdict by remember { mutableStateOf<Verdict?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }

    SectionCard(
        title = "Test the SMS reader",
        subtitle = "Paste a bank SMS to see what Spent Tracker understands from it",
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                checked = false
                saved = null
            },
            placeholder = { Text("e.g. Rs.450 spent on HDFC Bank Card x1234 at SWIGGY…") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        FilledTonalButton(
            onClick = {
                verdict = vm.testParse(text)
                checked = true
            },
            enabled = text.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Rounded.Science, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Check")
        }
        if (checked) {
            Spacer(Modifier.height(12.dp))
            val r = verdict?.parsed
            if (r == null) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Not counted", style = MaterialTheme.typography.titleSmall)
                        Text(verdict?.reason ?: "Not recognised.", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "If it really is a credit card spend, add it from Activity → Add spend.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val kind = when (r.kind) {
                            SmsKind.SPEND -> "Card spend"
                            SmsKind.REFUND -> "Refund"
                            SmsKind.PAYMENT -> "Bill payment"
                            SmsKind.STATEMENT -> "Statement"
                        }
                        Field("Type", kind)
                        Field(if (r.kind == SmsKind.STATEMENT) "Total due" else "Amount", Money.format(r.amountPaise, true))
                        Field("Bank", r.bank)
                        Field("Card", r.cardLast4?.let { "••$it" } ?: "Not found")
                        r.merchant?.let { Field("Merchant", it) }
                        r.availableLimitPaise?.let { Field("Available limit", Money.format(it, true)) }
                        r.minDuePaise?.let { Field("Minimum due", Money.format(it, true)) }
                        r.dueDate?.let { Field("Due date", it.format(Fmt.dayMonthYear)) }
                        if (r.isUpi) Field("Paid via", "UPI")
                        if (r.isBankAccount) Field("Paid from", "Bank account ••${r.cardLast4}")
                        if (r.kind == SmsKind.PAYMENT) Field("Counted?", "No. Card bill payments are never counted in spending")
                    }
                }
                Spacer(Modifier.height(10.dp))
                val s = saved
                if (s != null) {
                    Text(s, style = MaterialTheme.typography.bodyMedium, color = AppColors.Success)
                } else {
                    Button(
                        onClick = {
                            vm.addFromText(text) { ok ->
                                saved = if (ok) "Saved." else "Already saved earlier."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Save it") }
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

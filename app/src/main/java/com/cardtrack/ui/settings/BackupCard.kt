package com.cardtrack.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cardtrack.data.BackupData
import com.cardtrack.data.BackupFile
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import com.cardtrack.ui.components.SectionCard
import com.cardtrack.ui.theme.AppColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where the backup / restore flow is. */
sealed interface BackupUi {
    data object Idle : BackupUi
    data class Busy(val text: String) : BackupUi
    data class Result(val text: String, val error: Boolean = false) : BackupUi
    /** A backup file was picked; waiting for its password. */
    data class AskPassword(val uri: Uri, val error: String? = null) : BackupUi
    /** The backup is open; waiting for "Replace". */
    data class ConfirmRestore(val data: BackupData) : BackupUi
}

fun formatBackupTime(millis: Long): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    return "${at.format(Fmt.dayMonthYear)}, ${at.format(Fmt.time)}"
}

@Composable
fun BackupCard(vm: SettingsViewModel, lastBackupAt: Long?) {
    val ui by vm.backupUi.collectAsStateWithLifecycle()
    var choosingPassword by remember { mutableStateOf(false) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        vm.backup(it)
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vm.pickedRestoreFile(it) }
    val busy = ui is BackupUi.Busy

    SectionCard(
        title = "Backup & restore",
        subtitle = "Your transactions, notes, Don't count, categories, cards, limits and alerts in one password-protected " +
            "file. Save it to Google Drive or a computer, and restore it after reinstalling or on a new phone.",
    ) {
        Text(
            lastBackupAt?.let { "Last backup: ${formatBackupTime(it)}" } ?: "No backup yet",
            style = MaterialTheme.typography.bodyMedium,
        )
        when (val s = ui) {
            is BackupUi.Busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(s.text, style = MaterialTheme.typography.bodyMedium)
            }
            is BackupUi.Result -> Text(
                s.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (s.error) AppColors.Danger else AppColors.Success,
            )
            else -> Unit
        }
        Spacer(Modifier.height(6.dp))
        Button(onClick = { choosingPassword = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Backup, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Back up now")
        }
        OutlinedButton(onClick = { openLauncher.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Restore, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Restore from a backup")
        }
        Text(
            "The app still never goes online: Android's own file picker saves the file where you choose.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (choosingPassword) {
        NewPasswordDialog(
            onDismiss = { choosingPassword = false },
            onConfirm = { password ->
                choosingPassword = false
                vm.setBackupPassword(password)
                saveLauncher.launch("SpentTracker-backup-${LocalDate.now()}.spentbackup")
            },
        )
    }
    (ui as? BackupUi.AskPassword)?.let { s ->
        RestorePasswordDialog(
            error = s.error,
            onDismiss = vm::dismissBackup,
            onConfirm = { vm.unlock(s.uri, it) },
        )
    }
    (ui as? BackupUi.ConfirmRestore)?.let { s ->
        ConfirmRestoreDialog(s.data, onDismiss = vm::dismissBackup, onConfirm = { vm.restore(s.data) })
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, isError: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NewPasswordDialog(onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val tooShort = password.length < BackupFile.MIN_PASSWORD
    val mismatch = again.isNotEmpty() && again != password
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a backup password") },
        text = {
            Column {
                Text(
                    "You'll need it to restore. If you forget it, the backup can't be opened by anyone, including the developer.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(password, { password = it }, "Password (at least ${BackupFile.MIN_PASSWORD} characters)")
                Spacer(Modifier.height(8.dp))
                PasswordField(again, { again = it }, "Type it again", isError = mismatch)
                if (mismatch) {
                    Text("The passwords don't match", style = MaterialTheme.typography.bodySmall, color = AppColors.Danger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password.toCharArray()) }, enabled = !tooShort && again == password) {
                Text("Choose where to save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RestorePasswordDialog(error: String?, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Backup password") },
        text = {
            Column {
                Text("Enter the password you chose when you made this backup.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                PasswordField(password, { password = it }, "Password", isError = error != null)
                if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = AppColors.Danger)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password.toCharArray()) }, enabled = password.isNotEmpty()) { Text("Open") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ConfirmRestoreDialog(data: BackupData, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Replace with this backup?") },
        text = {
            Column {
                Text("Backup from ${formatBackupTime(data.createdAt)}", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    listOf(
                        Money.count(data.transactions.size, "transaction"),
                        Money.count(data.cards.size, "card or account", "cards and accounts"),
                        Money.count(data.budgets.size, "limit"),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Everything in the app now is replaced by the backup. Bank SMS that arrived after it was made are read " +
                        "again afterwards.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Replace", color = AppColors.Danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

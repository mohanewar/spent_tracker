package com.cardtrack.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class AppSettings(
    /** First alert at this % of a limit (a second alert always fires at 100%). */
    val alertThreshold: Int = 80,
    val notifyEveryTxn: Boolean = true,
    val utilizationAlerts: Boolean = true,
    val billReminderDays: Int = 3,
    val importDone: Boolean = false,
    /** Earliest SMS date imported so far (epoch millis); a re-check reads from here. */
    val importSince: Long? = null,
    /** SmsParser.VERSION the stored transactions were read with. */
    val parserVersion: Int = 1,
    /** Spending alert levels for the month across all counted cards, in paise, lowest first (up to 3). */
    val alertLevels: List<Long> = emptyList(),
    /** When the SMS inbox was last read (epoch millis); a refresh reads from a little before this. */
    val lastScanAt: Long? = null,
    /** Block screenshots and hide the app from the recent-apps preview. */
    val secureScreen: Boolean = true,
    /** "Show all spending": totals include spends marked "Don't count" (card bill payments never). Limits don't. */
    val includeNotCounted: Boolean = false,
    /** When the last backup file was saved (epoch millis). */
    val lastBackupAt: Long? = null,
)

class SettingsStore(private val context: Context) {
    private val kThreshold = intPreferencesKey("alert_threshold")
    private val kEveryTxn = booleanPreferencesKey("notify_every_txn")
    private val kUtil = booleanPreferencesKey("utilization_alerts")
    private val kBillDays = intPreferencesKey("bill_reminder_days")
    private val kImportDone = booleanPreferencesKey("import_done")
    private val kImportSince = longPreferencesKey("import_since")
    private val kParserVersion = intPreferencesKey("parser_version")
    private val kAlertLevels = stringPreferencesKey("alert_levels")
    private val kLastScan = longPreferencesKey("last_scan_at")
    private val kSecureScreen = booleanPreferencesKey("secure_screen")
    private val kIncludeNotCounted = booleanPreferencesKey("include_not_counted")
    private val kLastBackup = longPreferencesKey("last_backup_at")

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val n = transform(prefs.toSettings())
            prefs[kThreshold] = n.alertThreshold
            prefs[kEveryTxn] = n.notifyEveryTxn
            prefs[kUtil] = n.utilizationAlerts
            prefs[kBillDays] = n.billReminderDays
            prefs[kImportDone] = n.importDone
            if (n.importSince != null) prefs[kImportSince] = n.importSince else prefs.remove(kImportSince)
            prefs[kParserVersion] = n.parserVersion
            prefs[kAlertLevels] = n.alertLevels.joinToString(",")
            if (n.lastScanAt != null) prefs[kLastScan] = n.lastScanAt else prefs.remove(kLastScan)
            prefs[kSecureScreen] = n.secureScreen
            prefs[kIncludeNotCounted] = n.includeNotCounted
            if (n.lastBackupAt != null) prefs[kLastBackup] = n.lastBackupAt else prefs.remove(kLastBackup)
        }
    }

    private fun Preferences.toSettings() = AppSettings(
        alertThreshold = this[kThreshold] ?: 80,
        notifyEveryTxn = this[kEveryTxn] ?: true,
        utilizationAlerts = this[kUtil] ?: true,
        billReminderDays = this[kBillDays] ?: 3,
        importDone = this[kImportDone] ?: false,
        importSince = this[kImportSince],
        parserVersion = this[kParserVersion] ?: 1,
        alertLevels = this[kAlertLevels].orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() },
        lastScanAt = this[kLastScan],
        secureScreen = this[kSecureScreen] ?: true,
        includeNotCounted = this[kIncludeNotCounted] ?: false,
        lastBackupAt = this[kLastBackup],
    )
}

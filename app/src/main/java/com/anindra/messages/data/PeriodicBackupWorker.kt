package com.anindra.messages.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.anindra.messages.MessagesApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes an automatic plaintext snapshot (issue #290). A background worker
 * cannot prompt for a backup PIN, which is why the scheduled backup is the
 * unencrypted SQLite copy from issue #292.
 *
 * Security posture (Lane 6): device-bound encryption for this file was
 * considered and deliberately NOT adopted here — a Keystore-wrapped key that
 * no PIN can unlock would silently tie every periodic snapshot to this
 * install, and the restore path has no way to tell the user so. Instead the
 * exposure is bounded two ways the user can see: the settings warning string
 * (`settings_periodic_backup_unencrypted_warning`) beside the toggle, the
 * "(unencrypted)" marker in the recorded detail below, and rotation to the
 * newest [PeriodicBackupRotation.KEEP] plaintext copies (see that object for
 * the integrator wiring into the backup destination).
 */
class PeriodicBackupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = AutomaticBackup.run(applicationContext, runAttemptCount)
}

/**
 * A one-shot retry of a failed automatic backup, kept off the periodic cadence.
 *
 * A distinct class so the periodic job stays the only [PeriodicBackupWorker]
 * WorkManager holds; the scheduling tests read the schedule back by that class.
 */
class BackupRetryWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = AutomaticBackup.run(applicationContext, runAttemptCount)
}

/**
 * The shared body of an automatic backup.
 *
 * A transient failure is retried with WorkManager's exponential backoff, so a
 * momentary storage or MediaStore error costs seconds rather than a whole
 * interval. The retries are capped and then reported as success, because
 * returning failure would cancel the periodic schedule itself.
 */
internal object AutomaticBackup {

    /** Retries on top of the first run; keeps a broken destination finite. */
    const val RETRY_LIMIT = 3

    suspend fun run(appContext: Context, runAttemptCount: Int): ListenableWorker.Result {
        val app = appContext as? MessagesApplication ?: return ListenableWorker.Result.success()
        val repository = app.repository
        val settings = repository.settings
        if (!settings.periodicBackupEnabled) return ListenableWorker.Result.success()
        // Privacy mode turns backups off entirely; skip without recording a
        // failed export on every tick.
        if (!BackupPolicy.isBackupAllowed(settings.privacyModeEnabled)) {
            return ListenableWorker.Result.success()
        }
        val result = withContext(Dispatchers.IO) {
            repository.backupDatabaseUnencrypted(appContext)
        }
        settings.lastBackupAt = System.currentTimeMillis()
        return when (result) {
            is Repository.ExportResult.Success -> {
                settings.lastBackupOk = true
                settings.lastBackupDetail = "Saved ${result.fileName} (unencrypted)"
                ListenableWorker.Result.success()
            }
            is Repository.ExportResult.Error -> {
                settings.lastBackupOk = false
                settings.lastBackupDetail = result.message
                if (result.transient && runAttemptCount < RETRY_LIMIT) {
                    ListenableWorker.Result.retry()
                } else {
                    ListenableWorker.Result.success()
                }
            }
        }
    }
}

/**
 * Keep-newest-N rotation for plaintext periodic backups.
 *
 * Names are `messages_backup_<epochMillis>.db` (see Repository.writeBackup),
 * so the embedded number is the age order. Only `.db` copies rotate;
 * PIN-encrypted `.enc` exports are the user's deliberate archive and are
 * never pruned by this rule.
 *
 * Integrator wiring: after a successful periodic write, list the backup
 * destination (MediaStore `Documents/Messages`, or the SAF tree when one is
 * configured), pass the display names to [filesToPrune], and delete matches.
 * The worker itself has no destination-listing API today — that lives in
 * Repository, which is outside this lane.
 */
object PeriodicBackupRotation {

    /** Plaintext periodic copies kept; older ones are pruned on the next run. */
    const val KEEP = 3

    fun isUnencryptedBackupName(name: String): Boolean =
        name.startsWith("messages_backup_") && name.endsWith(".db")

    /** Names to delete so at most [keep] newest plaintext backups remain. */
    fun filesToPrune(names: Collection<String>, keep: Int = KEEP): List<String> {
        if (keep < 0) return names.filter { isUnencryptedBackupName(it) }
        return names.filter { isUnencryptedBackupName(it) }
            .sortedByDescending { embeddedMillis(it) }
            .drop(keep)
    }

    private fun embeddedMillis(name: String): Long =
        name.removePrefix("messages_backup_").removeSuffix(".db").toLongOrNull()
            ?: Long.MIN_VALUE
}
